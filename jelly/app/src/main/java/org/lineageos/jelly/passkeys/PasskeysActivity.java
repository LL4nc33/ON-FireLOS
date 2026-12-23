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

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceFragment;
import android.preference.PreferenceScreen;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import org.lineageos.jelly.R;
import org.lineageos.jelly.SettingsActivity;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Settings > Passkeys.
 *
 * Locked, the page shows only "Unlock" and "Delete all passkeys and reset" -
 * nothing about how many passkeys there are or for which sites. The passphrase
 * (same lockout and failure counting as a sign-in: only a wrong passphrase
 * counts) opens the vault; then the page lists the passkeys (domain, account,
 * created, last used) with delete, says whether the Keystore key sits in the
 * security chip, and offers "Change passphrase".
 *
 * The open vault and the list live only while the page is in front: onPause
 * closes the vault (zeroes the data key), forgets the list and locks the page.
 * Private keys are never kept: every load wipes them at once, only names and
 * dates stay. FLAG_SECURE on the page and its dialogs. The Delete buttons (one
 * passkey, all passkeys) act on a real touch only, like the passkey dialog's
 * Confirm, so an accessibility service cannot press them.
 *
 * "Delete all passkeys and reset" needs no passphrase (the way out of a
 * forgotten one) but a typed confirmation word; it deletes the store file and
 * the Keystore key, so the next passkey sets a new passphrase. It is refused
 * while a passkey dialog is open in a tab.
 *
 * All store work runs on {@link PasskeyBroker#WORKER}, one task at a time
 * together with the tabs' passkey requests.
 */
public class PasskeysActivity extends AppCompatActivity {

    private static final String TAG = "PasskeysActivity";

    /** What the page shows of one passkey: no key material. */
    private static final class Entry {
        final byte[] credId;
        final String rpId;
        final String userName;
        final String displayName;
        final long created;
        final long lastUsed;

        Entry(Passkey p) {
            credId = p.credId.clone();
            rpId = p.rpId;
            userName = p.userName;
            displayName = p.displayName;
            created = p.created;
            lastUsed = p.lastUsed;
        }
    }

    /** A worker result. */
    private static final class Result {
        static final int OK = 0;
        static final int BAD_PASSPHRASE = 1;
        static final int LOCKED = 2;
        static final int NO_STORE = 3;
        static final int CHANGED = 4;
        static final int ERROR = 5;
        static final int KEY_MISSING = 6;

        int kind = ERROR;
        long wait;
        Vault.Unlocked vault;
        List<Entry> entries;
        boolean hardware;
    }

    /** A change to the passkeys, run on the worker with the vault open. */
    private interface Change {
        /** Changes {@code keys} in place; returns the header to save them with. */
        Vault.Header apply(Vault.Unlocked vault, List<Passkey> keys)
                throws GeneralSecurityException;
    }

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private PasskeyStore mStore;

    // Main thread only.
    private Vault.Unlocked mVault;
    private final List<Entry> mEntries = new ArrayList<>();
    /** Bumped on every lock; worker results of an older session are dropped. */
    private int mSession;
    private boolean mResumed;
    private boolean mBusy;
    private PasskeyDialog mPassDialog;
    private AlertDialog mAlert;

    private PreferenceScreen mScreen;
    /** The Keystore key sits in secure hardware (read after unlocking). */
    private boolean mHardware;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // No screenshots, recordings or Recents thumbnail of the list.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(R.layout.passkeys_activity);
        SettingsActivity.colourNavigationBar(this);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        toolbar.setNavigationIcon(R.drawable.ic_back);
        toolbar.setNavigationOnClickListener(v -> finish());
        setTitle(R.string.passkeys_title);

        mStore = new PasskeyStore(PasskeyBroker.storeFile(this));
        // The rows are preferences, so the page looks like the settings it comes from.
        Page page = new Page();
        getFragmentManager().beginTransaction().replace(R.id.passkeys_content, page)
                .commitNow();
        mScreen = page.getPreferenceManager().createPreferenceScreen(this);
        page.setPreferenceScreen(mScreen);
        showLocked();
    }

    @Override
    protected void onResume() {
        super.onResume();
        mResumed = true;
    }

    @Override
    protected void onPause() {
        mResumed = false;
        lock();
        super.onPause();
    }

    // Locking

    /** Back to the locked page: vault closed, list forgotten, dialogs gone. */
    private void lock() {
        mSession++;
        mBusy = false;
        if (mVault != null) {
            mVault.close();
            mVault = null;
        }
        mEntries.clear();
        if (mPassDialog != null) {
            mPassDialog.dismiss();
            mPassDialog = null;
        }
        if (mAlert != null) {
            mAlert.dismiss();
            mAlert = null;
        }
        showLocked();
    }

    private void showLocked() {
        mScreen.removeAll();
        mScreen.addPreference(text(null, getText(R.string.passkeys_intro_locked)));
        mScreen.addPreference(action(R.string.passkeys_unlock, R.string.passkeys_unlock_summary,
                this::unlock));
        mScreen.addPreference(action(R.string.passkeys_reset, R.string.passkeys_reset_summary,
                this::askReset));
    }

    // Unlock

    private void unlock() {
        if (mBusy || mVault != null || !mResumed) {
            return;
        }
        mBusy = true;
        final int session = mSession;
        PasskeyBroker.WORKER.execute(() -> {
            boolean exists = mStore.exists();
            long wait = 0;
            if (exists) {
                try {
                    wait = mStore.waitMillis(PasskeyBroker.clock(this));
                } catch (IOException e) {
                    wait = 0;
                }
            }
            final long w = wait;
            mMain.post(() -> {
                if (session != mSession) {
                    return;
                }
                mBusy = false;
                if (!exists) {
                    info(getText(R.string.passkeys_no_store));
                } else {
                    askUnlockPassphrase(w);
                }
            });
        });
    }

    private void askUnlockPassphrase(long wait) {
        mPassDialog = PasskeyDialog.askPassphrase(this, getText(R.string.passkeys_title), false,
                new PasskeyDialog.PassphraseCallback() {
                    @Override
                    public void onPassphrase(PasskeyDialog dialog, char[] passphrase) {
                        submitUnlock(dialog, passphrase);
                    }

                    @Override
                    public void onCancel() {
                        mPassDialog = null;
                    }
                });
        if (wait > 0) {
            mPassDialog.showLocked(wait);
        }
    }

    private void submitUnlock(PasskeyDialog dialog, char[] pass) {
        final int session = mSession;
        PasskeyBroker.WORKER.execute(() -> {
            Result r = new Result();
            try {
                doUnlock(r, pass);
            } finally {
                Arrays.fill(pass, '\0');
            }
            mMain.post(() -> unlocked(dialog, session, r));
        });
    }

    /**
     * Worker: the same lockout and failure accounting as PasskeyBroker.unlock -
     * counted before the unlock, monotonic clock.
     */
    private void doUnlock(Result r, char[] pass) {
        List<Passkey> keys = null;
        Vault.Unlocked v = null;
        try {
            Lockout.Clock now = PasskeyBroker.clock(this);
            long wait = mStore.waitMillis(now);
            if (wait > 0) {
                r.kind = Result.LOCKED;
                r.wait = wait;
                return;
            }
            Vault.Header header = mStore.header();
            try {
                v = PasskeyBroker.unlockCounted(mStore, header, pass, now);
            } catch (Vault.BadPassphraseException e) {
                r.kind = Result.BAD_PASSPHRASE;
                r.wait = mStore.waitMillis(PasskeyBroker.clock(this));
                return;
            }
            keys = mStore.load(v);
            r.entries = entries(keys);
            r.hardware = KeystoreMac.isHardwareBacked();
            r.vault = v;
            v = null;
            r.kind = Result.OK;
        } catch (FileNotFoundException e) {
            // Deleted meanwhile ("Delete all" or another tab).
            r.kind = Result.NO_STORE;
        } catch (KeystoreMac.KeyMissingException e) {
            // The key is gone for good: only "Delete all" helps.
            r.kind = Result.KEY_MISSING;
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            // TEE or file trouble: not a wrong guess, nothing counted.
            Log.w(TAG, "unlock failed: " + e.getClass().getSimpleName());
            r.kind = Result.ERROR;
        } finally {
            wipe(keys);
            if (v != null) {
                v.close();
            }
        }
    }

    private void unlocked(PasskeyDialog dialog, int session, Result r) {
        if (session != mSession || !mResumed || !dialog.isShowing()) {
            // Left the page or cancelled meanwhile.
            if (r.vault != null) {
                r.vault.close();
            }
            return;
        }
        switch (r.kind) {
            case Result.OK:
                dialog.dismiss();
                mPassDialog = null;
                mVault = r.vault;
                mHardware = r.hardware;
                showList(r.entries);
                break;
            case Result.BAD_PASSPHRASE:
                dialog.showError(getText(R.string.passkey_passphrase_wrong));
                if (r.wait > 0) {
                    dialog.showLocked(r.wait);
                }
                break;
            case Result.LOCKED:
                dialog.showLocked(r.wait);
                break;
            case Result.NO_STORE:
                dialog.showInfo(getText(R.string.passkeys_no_store), () -> mPassDialog = null);
                break;
            case Result.KEY_MISSING:
                dialog.showInfo(getText(R.string.passkey_key_missing), () -> mPassDialog = null);
                break;
            default:
                dialog.showError(getText(R.string.passkey_error));
        }
    }

    // The list

    private void showList(List<Entry> entries) {
        mEntries.clear();
        mEntries.addAll(entries);
        mScreen.removeAll();
        mScreen.addPreference(text(getText(mHardware ? R.string.passkeys_hardware_yes
                : R.string.passkeys_hardware_no), getText(R.string.passkeys_intro_unlocked)));

        PreferenceCategory list = new PreferenceCategory(this);
        list.setTitle(getString(R.string.passkeys_count, mEntries.size()));
        mScreen.addPreference(list);
        if (mEntries.isEmpty()) {
            list.addPreference(text(null, getText(R.string.passkeys_empty)));
        }
        for (Entry e : mEntries) {
            Preference p = new Preference(this);
            p.setPersistent(false);
            p.setTitle(e.rpId);
            String created = getString(R.string.passkeys_created, date(e.created, false));
            String used = e.lastUsed == 0 ? getString(R.string.passkeys_never_used)
                    : getString(R.string.passkeys_last_used, date(e.lastUsed, true));
            p.setSummary(account(e) + "\n" + created + "\n" + used);
            // A tap asks whether to delete it; the bin says so.
            p.setWidgetLayoutResource(R.layout.passkeys_delete_widget);
            p.setOnPreferenceClickListener(x -> {
                askDelete(e);
                return true;
            });
            list.addPreference(p);
        }

        PreferenceCategory pass = new PreferenceCategory(this);
        pass.setTitle(R.string.passkeys_category_passphrase);
        mScreen.addPreference(pass);
        pass.addPreference(action(R.string.passkeys_change, R.string.passkeys_change_summary,
                this::changePassphrase));
        pass.addPreference(action(R.string.passkeys_lock, 0, this::lock));
        pass.addPreference(action(R.string.passkeys_reset, R.string.passkeys_reset_summary,
                this::askReset));
    }

    /** A row that only says something. */
    private Preference text(CharSequence title, CharSequence summary) {
        Preference p = new Preference(this);
        p.setPersistent(false);
        p.setSelectable(false);
        p.setTitle(title);
        p.setSummary(summary);
        return p;
    }

    private Preference action(int title, int summary, Runnable run) {
        Preference p = new Preference(this);
        p.setPersistent(false);
        p.setTitle(title);
        if (summary != 0) {
            p.setSummary(summary);
        }
        p.setOnPreferenceClickListener(x -> {
            run.run();
            return true;
        });
        return p;
    }

    /** Holds the rows; the activity fills it. */
    public static class Page extends PreferenceFragment {
    }

    private CharSequence account(Entry e) {
        if (e.displayName != null && e.userName != null && !e.displayName.equals(e.userName)) {
            return e.displayName + " (" + e.userName + ")";
        }
        if (e.displayName != null) {
            return e.displayName;
        }
        if (e.userName != null) {
            return e.userName;
        }
        return getText(R.string.passkey_unnamed_account);
    }

    private String date(long millis, boolean time) {
        int flags = DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_YEAR
                | DateUtils.FORMAT_ABBREV_MONTH;
        if (time) {
            flags |= DateUtils.FORMAT_SHOW_TIME;
        }
        return DateUtils.formatDateTime(this, millis, flags);
    }

    // Delete one, change passphrase

    private void askDelete(Entry e) {
        if (mBusy || mVault == null) {
            return;
        }
        final AlertDialog d = secure(new AlertDialog.Builder(this)
                .setTitle(R.string.passkeys_delete_title)
                .setMessage(getString(R.string.passkeys_delete_message, e.rpId, account(e)))
                .setPositiveButton(R.string.passkeys_delete_confirm, null)
                .setNegativeButton(android.R.string.cancel, (x, w) -> mAlert = null)
                .create());
        mAlert = d;
        d.show();
        // Delete acts on a real touch only (not an accessibility click).
        PasskeyDialog.guardRealTouch(d.getButton(AlertDialog.BUTTON_POSITIVE), () -> {
            if (mAlert != d) {
                return;
            }
            d.dismiss();
            mAlert = null;
            final byte[] id = e.credId;
            change((vault, keys) -> {
                for (int i = keys.size() - 1; i >= 0; i--) {
                    if (Arrays.equals(keys.get(i).credId, id)) {
                        keys.remove(i).wipe();
                    }
                }
                return vault.header();
            }, null, R.string.passkeys_deleted, null);
        });
    }

    private void changePassphrase() {
        if (mBusy || mVault == null) {
            return;
        }
        // The vault is open: only the new passphrase is asked for, twice.
        mPassDialog = PasskeyDialog.askPassphrase(this, getText(R.string.passkeys_change_title),
                true, new PasskeyDialog.PassphraseCallback() {
                    @Override
                    public void onPassphrase(PasskeyDialog dialog, char[] passphrase) {
                        change((vault, keys) -> vault.rewrap(passphrase,
                                vault.header().iterations(), KeystoreMac.existing()),
                                dialog, R.string.passkeys_changed, passphrase);
                    }

                    @Override
                    public void onCancel() {
                        mPassDialog = null;
                    }
                });
    }

    /**
     * Runs a change on the worker: the file must still be the one this page
     * unlocked (else the page locks); load, change, save, wipe.
     * {@code dialog} (may be null) is answered: dismissed on success, an error otherwise.
     * {@code secret} (may be null) is zeroed in every case once the change is over.
     */
    private void change(Change c, PasskeyDialog dialog, int doneMessage, char[] secret) {
        final Vault.Unlocked v = mVault;
        if (v == null || mBusy) {
            if (secret != null) {
                Arrays.fill(secret, '\0');
            }
            if (dialog != null) {
                dialog.dismiss();
            }
            return;
        }
        mBusy = true;
        final int session = mSession;
        PasskeyBroker.WORKER.execute(() -> {
            Result r = new Result();
            List<Passkey> keys = null;
            try {
                if (!Arrays.equals(mStore.header().encode(), v.header().encode())) {
                    // The passphrase was changed elsewhere meanwhile.
                    r.kind = Result.CHANGED;
                } else {
                    keys = mStore.load(v);
                    Vault.Header before = v.header();
                    Vault.Header h = c.apply(v, keys);
                    try {
                        mStore.save(h, keys, v);
                    } catch (IOException | GeneralSecurityException | RuntimeException e) {
                        // Not saved: the file still has the old header, so must the vault.
                        v.restoreHeader(before);
                        throw e;
                    }
                    r.entries = entries(keys);
                    r.kind = Result.OK;
                }
            } catch (FileNotFoundException e) {
                r.kind = Result.CHANGED;
            } catch (IOException | GeneralSecurityException | RuntimeException e) {
                // Includes "vault closed": the page was left meanwhile.
                Log.w(TAG, "change failed: " + e.getClass().getSimpleName());
                r.kind = Result.ERROR;
            } finally {
                wipe(keys);
                if (secret != null) {
                    Arrays.fill(secret, '\0');
                }
            }
            mMain.post(() -> changed(dialog, session, r, doneMessage));
        });
    }

    private void changed(PasskeyDialog dialog, int session, Result r, int doneMessage) {
        if (session != mSession) {
            return;
        }
        mBusy = false;
        switch (r.kind) {
            case Result.OK:
                if (dialog != null) {
                    dialog.dismiss();
                    mPassDialog = null;
                }
                showList(r.entries);
                Toast.makeText(this, doneMessage, Toast.LENGTH_SHORT).show();
                break;
            case Result.CHANGED:
                Toast.makeText(this, R.string.passkey_changed, Toast.LENGTH_LONG).show();
                lock();
                break;
            default:
                if (dialog != null && dialog.isShowing()) {
                    dialog.showError(getText(R.string.passkey_error));
                } else {
                    Toast.makeText(this, R.string.passkey_error, Toast.LENGTH_LONG).show();
                }
        }
    }

    // Delete all and reset (no passphrase)

    private void askReset() {
        if (mBusy) {
            return;
        }
        if (PasskeyBroker.isDialogOpen()) {
            Toast.makeText(this, R.string.passkeys_reset_busy, Toast.LENGTH_LONG).show();
            return;
        }
        final String word = getString(R.string.passkeys_reset_word);
        EditText field = new EditText(this);
        field.setHint(R.string.passkeys_reset_hint);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setFilterTouchesWhenObscured(true);
        // Typed on the keyboard only: an accessibility service cannot fill it in.
        PasskeyDialog.guardField(field);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        box.addView(field);

        AlertDialog d = secure(new AlertDialog.Builder(this)
                .setTitle(R.string.passkeys_reset)
                .setMessage(getString(R.string.passkeys_reset_message, word))
                .setView(box)
                .setPositiveButton(R.string.passkeys_reset_confirm, null)
                .setNegativeButton(android.R.string.cancel, (x, w) -> {
                    hideKeyboard(field);
                    mAlert = null;
                })
                .create());
        mAlert = d;
        if (d.getWindow() != null) {
            // At the top, as the passkey dialog: in landscape the keyboard takes
            // the lower half and would cover the buttons.
            WindowManager.LayoutParams lp = d.getWindow().getAttributes();
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.y = dp(16);
            d.getWindow().setAttributes(lp);
            d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        d.show();
        Button ok = d.getButton(AlertDialog.BUTTON_POSITIVE);
        ok.setEnabled(false);
        field.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                ok.setEnabled(matches(s));
            }
        });
        // Delete all acts on a real touch only (not an accessibility click).
        PasskeyDialog.guardRealTouch(ok, () -> {
            if (mAlert != d || !matches(field.getText())) {
                return;
            }
            if (PasskeyBroker.isDialogOpen()) {
                Toast.makeText(this, R.string.passkeys_reset_busy, Toast.LENGTH_LONG).show();
                return;
            }
            hideKeyboard(field);
            d.dismiss();
            mAlert = null;
            reset();
        });
        field.requestFocus();
    }

    /** DELETE, LÖSCHEN or LOESCHEN in any UI language (see PasskeyText). */
    static boolean matches(CharSequence typed) {
        return PasskeyText.isResetWord(typed);
    }

    private void reset() {
        lock();
        mBusy = true;
        final int session = mSession;
        PasskeyBroker.WORKER.execute(() -> {
            boolean ok;
            try {
                mStore.deleteAll();
                // The next vault gets a new key; also the only way to get rid of
                // a key whose vault is gone.
                KeystoreMac.deleteKey();
                ok = true;
            } catch (IOException | GeneralSecurityException | RuntimeException e) {
                Log.w(TAG, "reset failed: " + e.getClass().getSimpleName());
                ok = false;
            }
            final boolean done = ok;
            mMain.post(() -> {
                if (session == mSession) {
                    mBusy = false;
                }
                Toast.makeText(this, done ? R.string.passkeys_reset_done : R.string.passkey_error,
                        Toast.LENGTH_LONG).show();
            });
        });
    }

    // Helpers

    private void info(CharSequence message) {
        mAlert = secure(new AlertDialog.Builder(this)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, (d, w) -> mAlert = null)
                .create());
        mAlert.show();
    }

    private static AlertDialog secure(AlertDialog d) {
        if (d.getWindow() != null) {
            d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        return d;
    }

    /** Metadata of the loaded passkeys, sorted by site and account; no key material. */
    private static List<Entry> entries(List<Passkey> keys) {
        List<Entry> out = new ArrayList<>(keys.size());
        for (Passkey p : keys) {
            out.add(new Entry(p));
        }
        Collections.sort(out, (a, b) -> {
            int c = a.rpId.compareTo(b.rpId);
            return c != 0 ? c : Long.compare(a.created, b.created);
        });
        return out;
    }

    private static void wipe(List<Passkey> keys) {
        if (keys != null) {
            for (Passkey p : keys) {
                p.wipe();
            }
        }
    }

    private void hideKeyboard(View inWindow) {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null && inWindow.getWindowToken() != null) {
            imm.hideSoftInputFromWindow(inWindow.getWindowToken(), 0);
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
