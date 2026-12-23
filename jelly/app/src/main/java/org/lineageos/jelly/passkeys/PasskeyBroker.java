/*
 * Copyright (C) 2026 ON-FireLOS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.lineageos.jelly.passkeys;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import androidx.webkit.JavaScriptReplyProxy;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.lineageos.jelly.R;
import org.lineageos.jelly.webview.WebViewExt;
import org.lineageos.jelly.webview.WebViewExtActivity;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.IDN;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Passkey requests of one tab: the boundary between web pages and the passkeys.
 *
 * Requests arrive from the page shim over the JellyBridge web message listener
 * (WebApis), together with the sending frame's origin and whether it is the
 * main frame - both reported by the browser, never by the page. Everything the
 * page sends is checked here before any dialog, in this order:
 * main frame and https: origin, conditional mediation, authenticator
 * attachment, challenge, user id, rpId (Public Suffix List), ES256 offered,
 * one request per tab and origin, the tab's refusal gate. The rpId is
 * IDN.toASCII then RpId.normalize of the page's value (or of the origin's host)
 * and is the only rpId used afterwards: check, rpIdHash, storage, matching.
 * clientDataJSON is built here from the browser-reported origin.
 *
 * A page that reopens the dialog after every Cancel cannot trap the user:
 * {@link RefusalGate} keeps the tab dialog-free for 3 s after each close by the
 * user (one by the system does not count) and
 * for good after 3 closes, until the tab loads a new page.
 *
 * Every passkey operation runs on {@link #WORKER}, one at a time for the whole
 * process: unlock, load, change, save, wipe. Anything that changes the store
 * (also the settings page) must run there, so no two writers interleave.
 *
 * Replies: {"id":n,"last":true,"ok":true,"cred":{...}} or
 * {"id":n,"last":true,"err":"<DOMException name>"}. Main thread only.
 */
public final class PasskeyBroker {

    private static final String TAG = "PasskeyBroker";

    /** All work on the passkey store, one task at a time. */
    public static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    /** Loads the Public Suffix List once, off the main thread. */
    private static final ExecutorService PSL_LOADER = Executors.newSingleThreadExecutor();
    private static final Object PSL_LOCK = new Object();
    private static PublicSuffix sPsl;

    static final String STORE_FILE = "passkeys.jpks";
    static final int MAX_CHALLENGE = 1024;
    static final int MAX_USER_ID = 64;
    static final int MAX_CRED_ID = 1023;
    static final int MAX_CRED_LIST = 256;
    static final int MAX_RP_ID = 253;
    static final long CALIBRATION_MILLIS = 1000;

    private static final String NOT_ALLOWED = "NotAllowedError";
    private static final String NOT_SUPPORTED = "NotSupportedError";
    private static final String SECURITY = "SecurityError";
    private static final String INVALID_STATE = "InvalidStateError";
    private static final String ABORT = "AbortError";

    private final WebViewExtActivity mActivity;
    private final WebViewExt mView;
    private final boolean mIncognito;
    private final Context mApp;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    /** Requests still being checked (rpId check off the main thread). */
    private final List<Req> mPending = new ArrayList<>();
    /** The one request of this tab that is past the checks. */
    private Req mOpen;
    private boolean mReleased;
    /** Cancel-loop guard of this tab (main thread). */
    private final RefusalGate mGate = new RefusalGate();
    /** Bumped on every new document; a reply never goes to a later document. */
    private int mDocument;

    private final WebViewExt.PageListener mPageListener = (event, url, progress) -> {
        // A new document: whatever the old one asked for is over.
        if (event == WebViewExt.PAGE_STARTED) {
            mDocument++;
            mGate.newDocument();
            abortAll(false);
        }
    };

    public PasskeyBroker(WebViewExtActivity activity, WebViewExt view, boolean incognito) {
        mActivity = activity;
        mView = view;
        mIncognito = incognito;
        mApp = activity.getApplicationContext();
        view.addPageListener(mPageListener);
    }

    /** The store file; not touched by "clear browsing data", not backed up. */
    public static File storeFile(Context c) {
        return new File(c.getNoBackupFilesDir(), STORE_FILE);
    }

    /** True while a passkey dialog is on screen (browser control stays out). */
    public static boolean isDialogOpen() {
        return PasskeyDialog.isAnyOpen();
    }

    private static final class BadRequest extends Exception {
        final String name;

        BadRequest(String name) {
            super(name);
            this.name = name;
        }
    }

    /** One create or get, from the checks to the reply. Main thread, except where noted. */
    private static final class Req {
        final int id;
        final JavaScriptReplyProxy frame;
        final boolean create;
        final String origin;
        final String host;
        /** {@link #mDocument} when the request came in. */
        int document;
        String rpId;
        byte[] challenge;
        byte[] userId;
        String userName;
        String displayName;
        boolean credProps;
        List<byte[]> creds;
        /** Set on the main thread, read by the worker before it saves. */
        volatile boolean done;
        /**
         * A create's save has begun (set by the worker, together with the check
         * of {@code done}, under the request's lock). From then on an abort or a
         * new page no longer ends the request: the old passkey may already be
         * replaced, so the new one is delivered if the page can still take it.
         */
        boolean saving;
        PasskeyDialog dialog;
        Runnable showWhenFront;
        /** Unlocked while the account list is shown; closed whenever the request ends. */
        Vault.Unlocked vault;

        Req(int id, JavaScriptReplyProxy frame, boolean create, String origin, String host) {
            this.id = id;
            this.frame = frame;
            this.create = create;
            this.origin = origin;
            this.host = host;
        }
    }

    // Entry

    public void handle(JSONObject m, Uri sourceOrigin, boolean isMainFrame,
                       JavaScriptReplyProxy frame) {
        if (mReleased) {
            return;
        }
        String t = m.optString("t");
        int id = m.optInt("id");
        if ("pk.abort".equals(t)) {
            abort(id, sourceOrigin, isMainFrame);
            return;
        }
        boolean create = "pk.create".equals(t);
        if (!create && !"pk.get".equals(t)) {
            return;
        }
        try {
            // 1. Main frame, https: origin - both as the browser reports them.
            String host = sourceOrigin != null ? sourceOrigin.getHost() : null;
            if (!isMainFrame || sourceOrigin == null
                    || !"https".equals(lower(sourceOrigin.getScheme()))
                    || host == null || host.isEmpty()) {
                throw new BadRequest(NOT_ALLOWED);
            }
            Req r = new Req(id, frame, create, origin(sourceOrigin), lower(host));
            r.document = mDocument;
            // 2. No conditional mediation (no passkeys in autofill).
            if (!create && "conditional".equals(str(m, "mediation"))) {
                throw new BadRequest(NOT_SUPPORTED);
            }
            // 2b. A security key was asked for: this is a platform authenticator,
            // so it is not offered (as Chrome does), without a dialog.
            if (create && "cross-platform".equals(str(m, "attachment"))) {
                throw new BadRequest(NOT_ALLOWED);
            }
            // 3. Challenge.
            r.challenge = b64(m, "challenge", MAX_CHALLENGE);
            if (r.challenge == null) {
                throw new BadRequest(NOT_ALLOWED);
            }
            // 4. User id (create).
            if (create) {
                r.userId = b64(m, "userId", MAX_USER_ID);
                if (r.userId == null) {
                    throw new BadRequest(NOT_ALLOWED);
                }
                r.userName = PasskeyText.clean(str(m, "userName"), PasskeyText.MAX_NAME);
                r.displayName = PasskeyText.clean(str(m, "displayName"), PasskeyText.MAX_NAME);
                r.credProps = m.optBoolean("credProps", false);
            }
            r.creds = credList(m, create ? "exclude" : "allow");
            boolean es256 = !create || offersEs256(m);
            // 5. rpId: the page's, or the origin's host; punycode, normalized.
            // An empty rpId is not "the host" but invalid (as in Chrome).
            String pageRpId = str(m, "rpId");
            r.rpId = pageRpId != null && pageRpId.isEmpty() ? null
                    : rpId(pageRpId == null ? host : pageRpId);
            if (r.rpId == null) {
                throw new BadRequest(SECURITY);
            }
            mPending.add(r);
            PSL_LOADER.execute(() -> {
                PublicSuffix psl = publicSuffix(mApp);
                boolean ok = psl != null && RpId.allowed(r.rpId, r.host, psl);
                mMain.post(() -> checked(r, ok, es256));
            });
        } catch (BadRequest e) {
            WebReply.error(frame, id, e.name);
        }
    }

    /** The rest of the checks, back on the main thread. */
    private void checked(Req r, boolean rpIdAllowed, boolean es256) {
        if (!mPending.remove(r) || r.done || mReleased) {
            return;
        }
        if (!rpIdAllowed) {
            end(r, SECURITY);
            return;
        }
        // 6. ES256 among the offered algorithms.
        if (!es256) {
            end(r, NOT_SUPPORTED);
            return;
        }
        // 7. One request per tab; and the page must still be the one that asked.
        if (mOpen != null || !sameOrigin(mView.getUrl(), r.origin)
                || r.document != mDocument) {
            end(r, NOT_ALLOWED);
            return;
        }
        // 8. Cancel loop: no dialog right after the user closed one, none after
        // 3 in this document. The same answer as a cancel, so nothing new leaks.
        if (mGate.blocked(SystemClock.elapsedRealtime())) {
            end(r, NOT_ALLOWED);
            return;
        }
        mOpen = r;
        r.showWhenFront = () -> {
            r.showWhenFront = null;
            if (!r.done && !mReleased) {
                if (mIncognito) {
                    showIncognito(r);
                } else {
                    showDialog(r);
                }
            }
        };
        // Shown only while this tab is in front; otherwise once it is.
        mActivity.runWhenInFront(r.showWhenFront);
    }

    // Dialog

    private void showIncognito(Req r) {
        PasskeyDialog d = new PasskeyDialog(mActivity, r.rpId, null);
        r.dialog = d;
        d.showInfo(mActivity.getText(R.string.passkey_incognito), () -> refused(r, NOT_ALLOWED));
        d.show();
    }

    private void showDialog(Req r) {
        boolean exists = storeFile(mApp).isFile();
        CharSequence action;
        if (r.create) {
            String account = r.displayName != null ? r.displayName : r.userName;
            action = account != null
                    ? mActivity.getString(R.string.passkey_action_create, account)
                    : mActivity.getText(R.string.passkey_action_create_unnamed);
        } else {
            action = mActivity.getText(R.string.passkey_action_get);
        }
        PasskeyDialog d = new PasskeyDialog(mActivity, r.rpId, action);
        r.dialog = d;
        if (!r.create && !exists) {
            // No passkeys at all, so no passphrase either.
            d.showInfo(mActivity.getString(R.string.passkey_none, r.rpId),
                    () -> refused(r, NOT_ALLOWED));
            d.show();
            return;
        }
        boolean setNew = r.create && !exists;
        d.askPassphrase(setNew, new PasskeyDialog.PassphraseCallback() {
            @Override
            public void onPassphrase(PasskeyDialog dialog, char[] passphrase) {
                submit(r, passphrase, setNew);
            }

            @Override
            public void onCancel() {
                refused(r, NOT_ALLOWED);
            }
        });
        d.show();
        if (!setNew) {
            // Show a running lockout at once; the worker checks again before unlocking.
            WORKER.execute(() -> {
                long wait;
                try {
                    wait = new PasskeyStore(storeFile(mApp)).waitMillis(clock(mApp));
                } catch (IOException e) {
                    wait = 0;
                }
                if (wait > 0) {
                    final long w = wait;
                    mMain.post(() -> {
                        if (!r.done && r.dialog != null) {
                            r.dialog.showLocked(w);
                        }
                    });
                }
            });
        }
    }

    private void submit(Req r, char[] pass, boolean setNew) {
        if (r.done) {
            Arrays.fill(pass, '\0');
            return;
        }
        WORKER.execute(() -> {
            Outcome o;
            try {
                o = r.create ? doCreate(r, pass, setNew) : doGet(r, pass);
            } finally {
                Arrays.fill(pass, '\0');
            }
            mMain.post(() -> deliver(r, o));
        });
    }

    private void pick(Req r, byte[] credId) {
        Vault.Unlocked v = r.vault;
        r.vault = null;
        if (r.done || v == null) {
            if (v != null) {
                v.close();
            }
            return;
        }
        WORKER.execute(() -> {
            Outcome o = doPick(r, v, credId);
            mMain.post(() -> deliver(r, o));
        });
    }

    private void deliver(Req r, Outcome o) {
        if (r.done || mReleased) {
            if (o.vault != null) {
                o.vault.close();
            }
            return;
        }
        if (o.kind != Outcome.OK) {
            // A save that failed delivers nothing: Cancel, an abort or a new page
            // must be able to end the request again.
            synchronized (r) {
                r.saving = false;
            }
        }
        if (r.document != mDocument) {
            // A create that was saving when the page went away: its document is
            // gone, and the reply must never reach the next one. End it quietly.
            finish(r, true);
            if (o.vault != null) {
                o.vault.close();
            }
            return;
        }
        PasskeyDialog d = r.dialog;
        if (d == null || !d.isShowing()) {
            // Closed by the user while a create was saving: deliver what there is.
            if (o.kind == Outcome.OK) {
                end(r, o.cred);
            } else {
                if (o.vault != null) {
                    o.vault.close();
                }
                end(r, NOT_ALLOWED);
            }
            return;
        }
        switch (o.kind) {
            case Outcome.OK:
                end(r, o.cred);
                break;
            case Outcome.PICK: {
                r.vault = o.vault;
                List<CharSequence> labels = new ArrayList<>();
                for (String[] names : o.names) {
                    labels.add(label(names[0], names[1]));
                }
                final List<byte[]> ids = o.ids;
                d.showAccounts(labels, index -> pick(r, ids.get(index)));
                break;
            }
            case Outcome.BAD_PASSPHRASE:
                d.showError(mActivity.getText(R.string.passkey_passphrase_wrong));
                if (o.wait > 0) {
                    d.showLocked(o.wait);
                }
                break;
            case Outcome.LOCKED:
                d.showLocked(o.wait);
                break;
            case Outcome.EXCLUDED:
                d.showInfo(mActivity.getString(R.string.passkey_exists, r.rpId),
                        () -> refused(r, INVALID_STATE));
                break;
            case Outcome.NONE:
                d.showInfo(mActivity.getString(R.string.passkey_none, r.rpId),
                        () -> refused(r, NOT_ALLOWED));
                break;
            case Outcome.CHANGED:
                d.showInfo(mActivity.getText(R.string.passkey_changed),
                        () -> refused(r, NOT_ALLOWED));
                break;
            case Outcome.KEY_MISSING:
                d.showInfo(mActivity.getText(R.string.passkey_key_missing),
                        () -> refused(r, NOT_ALLOWED));
                break;
            default:
                d.showError(mActivity.getText(R.string.passkey_error));
        }
    }

    private CharSequence label(String userName, String displayName) {
        if (displayName != null && userName != null && !displayName.equals(userName)) {
            return displayName + "\n" + userName;
        }
        if (displayName != null) {
            return displayName;
        }
        if (userName != null) {
            return userName;
        }
        return mActivity.getText(R.string.passkey_unnamed_account);
    }

    // Ending

    /**
     * The dialog was closed: ends the request. Only a close by the user (Cancel,
     * Back, Close) feeds the loop guard; the system taking the window away does not.
     */
    private void refused(Req r, String err) {
        if (r.done) {
            return;
        }
        PasskeyDialog d = r.dialog;
        mGate.closed(SystemClock.elapsedRealtime(), d != null && d.closedByUser());
        // A create that is already saving goes on; its passkey is delivered.
        endUnlessSaving(r, err);
    }

    /**
     * Ends a request with an error unless a create's save is under way (an
     * abort, a new page, a late Cancel): that one is left to deliver its passkey.
     */
    private void endUnlessSaving(Req r, String err) {
        if (finish(r, false)) {
            WebReply.error(r.frame, r.id, err);
        }
    }

    /** Ends a request with an error (main thread). */
    private void end(Req r, String err) {
        if (finish(r, true)) {
            WebReply.error(r.frame, r.id, err);
        }
    }

    /** Ends a request with a credential (main thread). */
    private void end(Req r, JSONObject cred) {
        if (finish(r, true)) {
            WebReply.credential(r.frame, r.id, cred);
        }
    }

    /**
     * Marks the request done and tears it down. With {@code force} false a
     * request whose save has begun is left alone (false). The check and the
     * mark happen under the request's lock, the same lock the worker holds when
     * it checks {@code done} and claims the save: either the save never starts
     * (the old passkey stays) or the request is delivered.
     */
    private boolean finish(Req r, boolean force) {
        synchronized (r) {
            if (r.done || (!force && r.saving)) {
                return false;
            }
            r.done = true;
        }
        mPending.remove(r);
        if (mOpen == r) {
            mOpen = null;
        }
        if (r.showWhenFront != null) {
            mActivity.cancelWhenInFront(r.showWhenFront);
            r.showWhenFront = null;
        }
        if (r.vault != null) {
            r.vault.close();
            r.vault = null;
        }
        if (r.dialog != null) {
            r.dialog.dismiss();
            r.dialog = null;
        }
        return true;
    }

    private void abort(int id, Uri sourceOrigin, boolean isMainFrame) {
        if (!isMainFrame || sourceOrigin == null) {
            return;
        }
        String origin = origin(sourceOrigin);
        for (Req r : all()) {
            if (r.id == id && r.origin.equals(origin)) {
                endUnlessSaving(r, ABORT);
            }
        }
    }

    /**
     * Ends every request with AbortError; with {@code force} false a create
     * whose save is under way is left to finish (its reply then checks the document).
     */
    private void abortAll(boolean force) {
        for (Req r : all()) {
            if (force) {
                end(r, ABORT);
            } else {
                endUnlessSaving(r, ABORT);
            }
        }
    }

    private List<Req> all() {
        List<Req> list = new ArrayList<>(mPending);
        if (mOpen != null) {
            list.add(mOpen);
        }
        return list;
    }

    /** The tab is closing or its WebView is gone: every request ends with AbortError. */
    public void cancelAll() {
        abortAll(true);
        mReleased = true;
        mView.removePageListener(mPageListener);
    }

    // Work (WORKER thread)

    private static final class Outcome {
        static final int OK = 0;
        static final int PICK = 1;
        static final int BAD_PASSPHRASE = 2;
        static final int LOCKED = 3;
        static final int EXCLUDED = 4;
        static final int NONE = 5;
        static final int CHANGED = 6;
        static final int ERROR = 7;
        static final int KEY_MISSING = 8;

        final int kind;
        JSONObject cred;
        long wait;
        Vault.Unlocked vault;
        List<String[]> names;
        List<byte[]> ids;

        Outcome(int kind) {
            this.kind = kind;
        }

        static Outcome waiting(int kind, long wait) {
            Outcome o = new Outcome(kind);
            o.wait = wait;
            return o;
        }
    }

    /** Thrown inside the worker to end an operation with an outcome. */
    private static final class Stop extends Exception {
        final Outcome outcome;

        Stop(Outcome outcome) {
            super(null, null, false, false);
            this.outcome = outcome;
        }
    }

    /**
     * Lockout check, unlock, failure bookkeeping. The attempt is counted as a
     * failure BEFORE the unlock, so killing the process during the ~1.3 s it
     * takes does not save a guess; success resets the count, an error that is
     * not a wrong passphrase (Keystore, file) puts it back. Times come from the
     * monotonic clock ({@link Lockout}), not the wall clock.
     * Settings > Passkeys does the same ({@link #unlockCounted}).
     */
    private Vault.Unlocked unlock(PasskeyStore store, char[] pass)
            throws Stop, IOException, GeneralSecurityException {
        Lockout.Clock now = clock(mApp);
        long wait = store.waitMillis(now);
        if (wait > 0) {
            throw new Stop(Outcome.waiting(Outcome.LOCKED, wait));
        }
        try {
            return unlockCounted(store, store.header(), pass, now);
        } catch (Vault.BadPassphraseException e) {
            throw new Stop(Outcome.waiting(Outcome.BAD_PASSPHRASE,
                    store.waitMillis(clock(mApp))));
        } catch (KeystoreMac.KeyMissingException e) {
            throw new Stop(new Outcome(Outcome.KEY_MISSING));
        }
    }

    /**
     * Count first, then unlock: a wrong passphrase stays counted (and throws
     * BadPassphraseException), success resets the count, any other error
     * restores the count from before and is rethrown. Worker thread.
     */
    static Vault.Unlocked unlockCounted(PasskeyStore store, Vault.Header header, char[] pass,
                                        Lockout.Clock now)
            throws IOException, GeneralSecurityException {
        PasskeyStore.Failures before = store.recordFailure(now);
        Vault.Unlocked v;
        try {
            v = Vault.unlock(header, pass, KeystoreMac.existing());
        } catch (Vault.BadPassphraseException e) {
            throw e;
        } catch (GeneralSecurityException | RuntimeException e) {
            // Not a guess the user could learn anything from: not counted.
            try {
                store.restoreFailures(before);
            } catch (IOException ignored) {
                // Counted once too often; harmless.
            }
            throw e;
        }
        try {
            store.resetFailures();
        } catch (IOException e) {
            // The passphrase was right: go on. The count stays as it is, which
            // errs towards locking; the next success resets it.
            Log.w(TAG, "Cannot reset the failure count: " + e.getClass().getSimpleName());
        }
        return v;
    }

    /** Now on the monotonic clock, with the boot it belongs to. */
    static Lockout.Clock clock(Context c) {
        int boot = Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        return new Lockout.Clock(boot, SystemClock.elapsedRealtime());
    }

    private Outcome doCreate(Req r, char[] pass, boolean setNew) {
        PasskeyStore store = new PasskeyStore(storeFile(mApp));
        Vault.Unlocked v = null;
        List<Passkey> keys = null;
        try {
            long now = System.currentTimeMillis();
            if (setNew) {
                if (store.exists()) {
                    // Another tab set the passphrase meanwhile.
                    return new Outcome(Outcome.CHANGED);
                }
                // A new vault gets a new TEE key; a leftover one is of no use.
                KeystoreMac.deleteKey();
                v = Vault.create(pass, Vault.calibrate(CALIBRATION_MILLIS), new KeystoreMac());
                keys = new ArrayList<>();
            } else {
                v = unlock(store, pass);
                keys = store.load(v);
            }
            byte[] clientData = WebAuthnData.clientDataJson("webauthn.create", r.challenge,
                    r.origin);
            Authenticator.Created c;
            try {
                c = Authenticator.create(keys, r.rpId, r.userId, r.userName, r.displayName,
                        sha256(clientData), r.creds, now);
            } catch (Authenticator.ExcludedException e) {
                return new Outcome(Outcome.EXCLUDED);
            }
            // Same site and same account: the new passkey replaces the old one.
            for (Iterator<Passkey> it = keys.iterator(); it.hasNext(); ) {
                Passkey p = it.next();
                if (p.rpId.equals(r.rpId) && Arrays.equals(p.userHandle, r.userId)) {
                    p.wipe();
                    it.remove();
                }
            }
            keys.add(c.key);
            synchronized (r) {
                if (r.done) {
                    // Cancelled while we worked: store nothing, the old passkey stays.
                    return new Outcome(Outcome.ERROR);
                }
                // From here on the request is not ended by an abort or a new page.
                r.saving = true;
            }
            store.save(v.header(), keys, v);

            JSONObject cred = credBase(c.key.credId, clientData);
            cred.put("attestationObject", B64.url(c.attestationObject));
            cred.put("authData", B64.url(c.authData));
            cred.put("publicKey", B64.url(c.spki));
            cred.put("alg", -7);
            JSONObject ext = new JSONObject();
            if (r.credProps) {
                ext.put("credProps", new JSONObject().put("rk", true));
            }
            cred.put("ext", ext);
            Outcome o = new Outcome(Outcome.OK);
            o.cred = cred;
            return o;
        } catch (Stop s) {
            return s.outcome;
        } catch (KeystoreMac.KeyMissingException e) {
            return new Outcome(Outcome.KEY_MISSING);
        } catch (GeneralSecurityException | IOException | JSONException | RuntimeException e) {
            Log.w(TAG, "Passkey create failed: " + e.getClass().getSimpleName());
            return new Outcome(Outcome.ERROR);
        } finally {
            wipe(keys);
            if (v != null) {
                v.close();
            }
        }
    }

    private Outcome doGet(Req r, char[] pass) {
        PasskeyStore store = new PasskeyStore(storeFile(mApp));
        Vault.Unlocked v = null;
        List<Passkey> keys = null;
        try {
            if (!store.exists()) {
                return new Outcome(Outcome.NONE);
            }
            v = unlock(store, pass);
            keys = store.load(v);
            List<Passkey> found = Authenticator.candidates(keys, r.rpId, r.creds);
            if (found.isEmpty()) {
                return new Outcome(Outcome.NONE);
            }
            if (found.size() == 1) {
                return sign(r, store, v, keys, found.get(0));
            }
            // Several accounts: the user picks one; the vault stays open until then.
            Outcome o = new Outcome(Outcome.PICK);
            o.names = new ArrayList<>();
            o.ids = new ArrayList<>();
            for (Passkey p : found) {
                o.names.add(new String[] {p.userName, p.displayName});
                o.ids.add(p.credId.clone());
            }
            o.vault = v;
            v = null;
            return o;
        } catch (Stop s) {
            return s.outcome;
        } catch (GeneralSecurityException | IOException | JSONException | RuntimeException e) {
            Log.w(TAG, "Passkey get failed: " + e.getClass().getSimpleName());
            return new Outcome(Outcome.ERROR);
        } finally {
            wipe(keys);
            if (v != null) {
                v.close();
            }
        }
    }

    private Outcome doPick(Req r, Vault.Unlocked v, byte[] credId) {
        PasskeyStore store = new PasskeyStore(storeFile(mApp));
        List<Passkey> keys = null;
        try {
            // The store may have changed while the list was shown (another tab,
            // the settings page): read it again, under the same passphrase only.
            if (!store.exists() || !Arrays.equals(store.header().encode(), v.header().encode())) {
                return new Outcome(Outcome.CHANGED);
            }
            keys = store.load(v);
            for (Passkey p : Authenticator.candidates(keys, r.rpId, r.creds)) {
                if (Arrays.equals(p.credId, credId)) {
                    return sign(r, store, v, keys, p);
                }
            }
            return new Outcome(Outcome.CHANGED);
        } catch (GeneralSecurityException | IOException | JSONException | RuntimeException e) {
            Log.w(TAG, "Passkey get failed: " + e.getClass().getSimpleName());
            return new Outcome(Outcome.ERROR);
        } finally {
            wipe(keys);
            v.close();
        }
    }

    /** Signs, saves the raised counter, and only then builds the reply. */
    private Outcome sign(Req r, PasskeyStore store, Vault.Unlocked v, List<Passkey> keys,
                         Passkey p) throws GeneralSecurityException, IOException, JSONException {
        byte[] clientData = WebAuthnData.clientDataJson("webauthn.get", r.challenge, r.origin);
        Authenticator.Asserted a = Authenticator.getAssertion(p, sha256(clientData),
                System.currentTimeMillis());
        if (r.done) {
            return new Outcome(Outcome.ERROR);
        }
        store.save(v.header(), keys, v);
        JSONObject cred = credBase(p.credId, clientData);
        cred.put("authenticatorData", B64.url(a.authData));
        cred.put("signature", B64.url(a.signature));
        cred.put("userHandle", B64.url(p.userHandle));
        cred.put("ext", new JSONObject());
        Outcome o = new Outcome(Outcome.OK);
        o.cred = cred;
        return o;
    }

    private static JSONObject credBase(byte[] credId, byte[] clientData) throws JSONException {
        JSONObject cred = new JSONObject();
        String id = B64.url(credId);
        cred.put("id", id);
        cred.put("rawId", id);
        cred.put("type", "public-key");
        cred.put("clientDataJSON", B64.url(clientData));
        cred.put("transports", new JSONArray().put("internal"));
        return cred;
    }

    private static void wipe(List<Passkey> keys) {
        if (keys != null) {
            for (Passkey p : keys) {
                p.wipe();
            }
        }
    }

    private static byte[] sha256(byte[] in) throws GeneralSecurityException {
        return MessageDigest.getInstance("SHA-256").digest(in);
    }

    // Public Suffix List

    private static PublicSuffix publicSuffix(Context c) {
        synchronized (PSL_LOCK) {
            if (sPsl == null) {
                try (InputStream in = c.getResources().openRawResource(
                        R.raw.public_suffix_list)) {
                    sPsl = PublicSuffix.load(in);
                } catch (IOException | RuntimeException e) {
                    // Without the list no rpId passes (SecurityError); tried again next time.
                    Log.w(TAG, "Cannot load the Public Suffix List: "
                            + e.getClass().getSimpleName());
                }
            }
            return sPsl;
        }
    }

    // Request fields

    /** Page rpId or origin host → punycode → normalized; null if unusable. */
    static String rpId(String raw) {
        if (raw == null || raw.length() > MAX_RP_ID * 4) {
            return null;
        }
        String ascii;
        try {
            ascii = IDN.toASCII(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
        String rp = RpId.normalize(ascii);
        return rp != null && rp.length() <= MAX_RP_ID ? rp : null;
    }

    /** scheme://host[:port] of the frame, as the browser reported it. */
    private static String origin(Uri o) {
        String s = lower(o.getScheme()) + "://" + lower(o.getHost());
        return o.getPort() != -1 ? s + ":" + o.getPort() : s;
    }

    private static boolean sameOrigin(String url, String origin) {
        if (url == null) {
            return false;
        }
        Uri u = Uri.parse(url);
        if (u.getScheme() == null || u.getHost() == null) {
            return false;
        }
        int port = u.getPort();
        if (port == 443 && "https".equals(lower(u.getScheme()))) {
            port = -1;
        }
        String s = lower(u.getScheme()) + "://" + lower(u.getHost());
        return (port != -1 ? s + ":" + port : s).equals(origin);
    }

    private static String lower(String s) {
        return s == null ? null : s.toLowerCase(Locale.ROOT);
    }

    /** A string member, or null (JSON null and other types included). */
    private static String str(JSONObject m, String key) {
        Object v = m.opt(key);
        return v instanceof String ? (String) v : null;
    }

    /** Base64url member of 1..max bytes; null if missing, empty, too long or malformed. */
    private static byte[] b64(JSONObject m, String key, int max) {
        String s = str(m, key);
        return s != null ? b64(s, max) : null;
    }

    private static byte[] b64(String s, int max) {
        // Length check first: a 2 MB challenge is never decoded.
        if (s.isEmpty() || s.length() > (max * 4 + 2) / 3) {
            return null;
        }
        try {
            byte[] b = B64.fromUrl(s);
            return b.length == 0 || b.length > max ? null : b;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** exclude[] / allow[]: base64url credential ids. Missing = empty; anything odd = NotAllowedError. */
    private static List<byte[]> credList(JSONObject m, String key) throws BadRequest {
        Object v = m.opt(key);
        if (v == null || v == JSONObject.NULL) {
            return Collections.emptyList();
        }
        if (!(v instanceof JSONArray) || ((JSONArray) v).length() > MAX_CRED_LIST) {
            throw new BadRequest(NOT_ALLOWED);
        }
        JSONArray a = (JSONArray) v;
        List<byte[]> out = new ArrayList<>(a.length());
        for (int i = 0; i < a.length(); i++) {
            Object e = a.opt(i);
            byte[] id = e instanceof String ? b64((String) e, MAX_CRED_ID) : null;
            if (id == null) {
                throw new BadRequest(NOT_ALLOWED);
            }
            out.add(id);
        }
        return out;
    }

    /**
     * algs[]: the page's pubKeyCredParams algorithms. Empty or missing means
     * WebAuthn's default list (ES256 and RS256), so ES256 is offered.
     */
    private static boolean offersEs256(JSONObject m) {
        Object v = m.opt("algs");
        if (v == null || v == JSONObject.NULL) {
            return true;
        }
        if (!(v instanceof JSONArray)) {
            return false;
        }
        JSONArray a = (JSONArray) v;
        if (a.length() == 0) {
            return true;
        }
        for (int i = 0; i < a.length(); i++) {
            Object e = a.opt(i);
            if (e instanceof Number && ((Number) e).doubleValue() == -7) {
                return true;
            }
        }
        return false;
    }

    /** The two reply shapes. */
    private static final class WebReply {
        static void error(JavaScriptReplyProxy frame, int id, String name) {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("last", true);
                o.put("err", name);
            } catch (JSONException ignored) {
            }
            post(frame, o);
        }

        static void credential(JavaScriptReplyProxy frame, int id, JSONObject cred) {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("last", true);
                o.put("ok", true);
                o.put("cred", cred);
            } catch (JSONException ignored) {
            }
            post(frame, o);
        }

        private static void post(JavaScriptReplyProxy frame, JSONObject o) {
            if (frame == null) {
                return;
            }
            try {
                frame.postMessage(o.toString());
            } catch (RuntimeException e) {
                // The frame is gone.
            }
        }
    }
}
