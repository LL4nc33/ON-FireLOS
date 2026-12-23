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

package org.lineageos.jelly.control;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.WebSettings;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.lineageos.jelly.MainActivity;
import org.lineageos.jelly.R;
import org.lineageos.jelly.control.BrowserControl.Job;
import org.lineageos.jelly.control.Tabs.Tab;
import org.lineageos.jelly.passkeys.PasskeyBroker;
import org.lineageos.jelly.utils.IntentUtils;
import org.lineageos.jelly.webapp.WebAppManifest;
import org.lineageos.jelly.webview.WebViewExt;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The commands of the browser bridge (BrowserControl), on the main thread.
 *
 * What happens inside a page is done by res/raw/browser_control.js,
 * evaluated in the main frame for each step; it answers with a plain object.
 * Everything that waits - for a page to load, for a navigation after a click
 * - answers by the job's deadline at the latest, with what is there by then.
 */
final class Commands {

    private static final String TAG = BrowserControl.TAG;

    /** After a click, Enter or a submit: how long a navigation may take to start. */
    private static final long NAV_START_MS = 3000;
    /** A same-document navigation (pushState) may still be followed by a real one. */
    private static final long HISTORY_SETTLE_MS = 400;
    /** Between finger down and up of a tap. */
    private static final long TAP_MS = 60;
    /** play() is asynchronous: how long to give it before looking. */
    private static final long MEDIA_SETTLE_MS = 800;
    /** How long a play() may go without a touch after the page asked for one. */
    private static final long MEDIA_UNLOCK_MS = 3000;

    private static final int MAX_ELEMENTS = 150;
    private static final int TEXT_DEFAULT = 6000;
    private static final int TEXT_MIN = 100;
    private static final int TEXT_MAX = 100000;
    private static final Set<String> KEYS = new HashSet<>(Arrays.asList(
            "Enter", "Escape", "Tab", "PageDown", "PageUp", "Home", "End"));

    private static final Handler sMain = new Handler(Looper.getMainLooper());
    private static String sControl;
    private static String sReadability;

    private Commands() {
    }

    static void run(Context c, Job job) {
        if (job.isDone()) {
            return;
        }
        // While a passkey dialog is open the assistant keeps its hands off the browser.
        if (PasskeyBroker.isDialogOpen()) {
            job.fail("passkey dialog open");
            return;
        }
        try {
            dispatch(c, job);
        } catch (RuntimeException e) {
            Log.w(TAG, "Command failed: " + e.getClass().getSimpleName());
            job.fail("internal error");
        }
    }

    private static void dispatch(Context c, Job job) {
        switch (str(job.req, "cmd")) {
            case "tabs":
                tabs(job);
                break;
            case "open":
                open(c, job);
                break;
            case "switch":
                switchTo(c, job);
                break;
            case "close":
                close(job);
                break;
            case "nav":
                nav(job);
                break;
            case "read":
                read(c, job);
                break;
            case "act":
                act(c, job);
                break;
            case "media":
                media(c, job);
                break;
            default:
                job.fail("unknown cmd");
        }
    }

    // Tabs

    private static void tabs(Job job) {
        JSONArray list = new JSONArray();
        for (Tab tab : Tabs.list()) {
            JSONObject o = new JSONObject();
            put(o, "id", tab.id);
            put(o, "title", nz(tab.view.getTitle()));
            put(o, "url", nz(tab.view.getUrl()));
            put(o, "front", tab.isFront());
            put(o, "incognito", tab.incognito);
            put(o, "webapp", tab.webapp);
            put(o, "loading", tab.view.isLoading());
            list.put(o);
        }
        JSONObject o = new JSONObject();
        put(o, "tabs", list);
        job.reply(o);
    }

    /** The tab a command is about; fails the job and returns null if there is none. */
    private static Tab target(Job job) {
        String id = str(job.req, "tab");
        Tab tab;
        if (id.isEmpty()) {
            tab = Tabs.defaultTab();
            if (tab == null) {
                job.fail("no tab open");
                return null;
            }
        } else if (Tabs.BACKGROUND.equals(id)) {
            tab = Tabs.background(null, false);
            if (tab == null) {
                job.fail("no background tab");
                return null;
            }
        } else {
            tab = Tabs.find(id);
            if (tab == null) {
                job.fail("no such tab");
                return null;
            }
        }
        Tabs.touch(tab);
        return tab;
    }

    /** http, https, about:, or an address without a scheme ("example.org", "host:8080"). */
    static boolean webAddress(String url) {
        String scheme = Uri.parse(url).getScheme();
        // "host:8080" reads as scheme "host"; only a real host name counts here (localhost
        // or a name with a dot), so "javascript:1/..." is not taken for one.
        if (scheme == null || url.matches(
                "(?i)^(localhost|[a-z0-9-]+(\\.[a-z0-9-]+)+):[0-9]+([/?#].*)?$")) {
            return true;
        }
        return scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https")
                || scheme.equalsIgnoreCase("about");
    }

    private static void open(Context c, Job job) {
        String url = str(job.req, "url").trim();
        if (url.isEmpty()) {
            job.fail("url missing");
            return;
        }
        // Web addresses only: a javascript:, file: or intent: address from the assistant
        // (a prompt injected into it, say) never reaches a page.
        if (!webAddress(url)) {
            job.fail("only http and https addresses");
            return;
        }
        String id = str(job.req, "tab");
        if (job.req.optBoolean("background") || Tabs.BACKGROUND.equals(id)) {
            load(job, Tabs.background(c, true), url);
            return;
        }
        Tab tab = null;
        if (!job.req.optBoolean("newTab")) {
            if (!id.isEmpty()) {
                tab = Tabs.find(id);
                if (tab == null) {
                    job.fail("no such tab");
                    return;
                }
            } else {
                tab = Tabs.defaultTab();
            }
        }
        // A web app window shows its own pages only; anything else gets a tab.
        if (tab != null && tab.webapp
                && !WebAppManifest.isInScope(tab.view.getWebAppScope(), url)) {
            tab = null;
        }
        if (tab == null) {
            openWindow(c, job, url);
            return;
        }
        Tabs.touch(tab);
        Tabs.toFront(c, tab);
        load(job, tab, url);
    }

    private static void load(Job job, Tab tab, String url) {
        tab.token = null;
        PageWait wait = new PageWait(job, tab, navigated -> job.reply(page(tab, true)));
        tab.view.loadUrl(url);
        wait.arm(job.remaining());
    }

    /** A new browser window; answers once its page has loaded. */
    private static void openWindow(Context c, Job job, String url) {
        Intent intent = new Intent(c, MainActivity.class)
                .setData(Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NEW_DOCUMENT
                        | Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                .putExtra(IntentUtils.EXTRA_INCOGNITO, false);
        final Runnable[] giveUp = new Runnable[1];
        // The window reports in while it is set up, before it starts loading.
        Consumer<Tab> waiter = new Consumer<Tab>() {
            @Override
            public void accept(Tab tab) {
                if (tab.webapp) {
                    return;
                }
                Tabs.removeListener(this);
                sMain.removeCallbacks(giveUp[0]);
                if (job.isDone()) {
                    return;
                }
                PageWait wait = new PageWait(job, tab, navigated -> job.reply(page(tab, true)));
                wait.arm(job.remaining());
            }
        };
        giveUp[0] = () -> {
            Tabs.removeListener(waiter);
            job.fail("the new tab did not open");
        };
        Tabs.addListener(waiter);
        try {
            c.startActivity(intent);
        } catch (RuntimeException e) {
            Tabs.removeListener(waiter);
            job.fail("cannot open a tab");
            return;
        }
        sMain.postDelayed(giveUp[0], job.remaining());
    }

    private static void switchTo(Context c, Job job) {
        String id = str(job.req, "tab");
        if (id.isEmpty()) {
            job.fail("tab missing");
            return;
        }
        if (Tabs.BACKGROUND.equals(id)) {
            // Its page is shown by opening the address visibly.
            job.fail("the background tab cannot be shown");
            return;
        }
        Tab tab = Tabs.find(id);
        if (tab == null) {
            job.fail("no such tab");
            return;
        }
        Tabs.touch(tab);
        Tabs.toFront(c, tab);
        JSONObject o = new JSONObject();
        put(o, "tab", tab.id);
        job.reply(o);
    }

    private static void close(Job job) {
        String id = str(job.req, "tab");
        if (id.isEmpty()) {
            job.fail("tab missing");
            return;
        }
        if (Tabs.BACKGROUND.equals(id)) {
            Tabs.releaseBackground();
            job.reply(null);
            return;
        }
        Tab tab = Tabs.find(id);
        if (tab == null) {
            job.fail("no such tab");
            return;
        }
        tab.activity.finishAndRemoveTask();
        job.reply(null);
    }

    private static void nav(Job job) {
        Tab tab = target(job);
        if (tab == null) {
            return;
        }
        WebViewExt view = tab.view;
        Runnable go;
        switch (str(job.req, "action")) {
            case "back":
                if (!view.canGoBack()) {
                    job.fail("no page to go back to");
                    return;
                }
                go = view::goBack;
                break;
            case "forward":
                if (!view.canGoForward()) {
                    job.fail("no page to go forward to");
                    return;
                }
                go = view::goForward;
                break;
            case "reload":
                go = view::reload;
                break;
            default:
                job.fail("unknown action");
                return;
        }
        tab.token = null;
        PageWait wait = new PageWait(job, tab, navigated -> job.reply(page(tab, false)));
        go.run();
        wait.arm(NAV_START_MS);
    }

    // Reading

    private static void read(Context c, Job job) {
        Tab tab = target(job);
        if (tab == null || !javascript(tab, job)) {
            return;
        }
        String what = str(job.req, "what");
        if (what.isEmpty()) {
            what = "both";
        }
        if (!what.equals("both") && !what.equals("text") && !what.equals("elements")) {
            job.fail("what must be elements, text or both");
            return;
        }
        boolean text = !what.equals("elements");
        boolean elements = !what.equals("text");
        JSONObject args = new JSONObject();
        put(args, "op", "read");
        put(args, "text", text);
        put(args, "elements", elements);
        put(args, "max", Math.max(TEXT_MIN, Math.min(TEXT_MAX,
                job.req.optInt("max", TEXT_DEFAULT))));
        put(args, "from", Math.max(1, job.req.optInt("from", 1)));
        put(args, "limit", MAX_ELEMENTS);
        put(args, "token", tab.token != null ? tab.token : "");
        script(c, tab, args, text, job, res -> {
            if (failed(job, res)) {
                return;
            }
            JSONObject o = page(tab, false);
            boolean more = false;
            if (elements) {
                tab.token = res.optString("token", tab.token);
                JSONArray list = res.optJSONArray("elements");
                put(o, "elements", list != null ? list : new JSONArray());
                more = res.optBoolean("elementsMore");
                if (res.has("next")) {
                    put(o, "next", res.optInt("next"));
                }
            }
            if (text) {
                put(o, "text", res.optString("text"));
                more |= res.optBoolean("textMore");
            }
            put(o, "more", more);
            job.reply(o);
        });
    }

    // Acting

    private static void act(Context c, Job job) {
        Tab tab = target(job);
        if (tab == null || !javascript(tab, job)) {
            return;
        }
        String action = str(job.req, "action");
        int n = job.req.optInt("n", 0);
        JSONObject args = new JSONObject();
        put(args, "token", tab.token != null ? tab.token : "");
        put(args, "n", n);
        put(args, "text", str(job.req, "text"));
        put(args, "submit", job.req.optBoolean("submit"));
        put(args, "key", str(job.req, "key"));
        put(args, "direction", str(job.req, "direction"));
        boolean navigating;
        switch (action) {
            case "click":
            case "type":
            case "select":
            case "check":
                if (n < 1) {
                    job.fail("n missing");
                    return;
                }
                if (action.equals("click")) {
                    click(c, job, tab, args);
                    return;
                }
                navigating = action.equals("type") && job.req.optBoolean("submit");
                break;
            case "key":
                if (!KEYS.contains(str(job.req, "key"))) {
                    job.fail("unknown key");
                    return;
                }
                navigating = str(job.req, "key").equals("Enter");
                break;
            case "scroll":
            case "find":
                navigating = false;
                break;
            default:
                job.fail("unknown action");
                return;
        }
        put(args, "op", action);
        // Listening already: the script itself may start the navigation.
        final JSONObject[] result = new JSONObject[1];
        PageWait wait = navigating
                ? new PageWait(job, tab, navigated -> replyAct(job, tab, result[0], navigated))
                : null;
        script(c, tab, args, false, job, res -> {
            if (failed(job, res)) {
                if (wait != null) {
                    wait.cancel();
                }
                return;
            }
            result[0] = res;
            if (wait != null && res.optBoolean("nav")) {
                wait.arm(NAV_START_MS);
            } else {
                if (wait != null) {
                    wait.cancel();
                }
                replyAct(job, tab, res, false);
            }
        });
    }

    /**
     * In the window in front, a tap on the WebView where the element is: a
     * real touch, which sites that want a user gesture (playing a video,
     * opening a window) accept. Where the element is covered, off screen, or
     * the tab is not on screen at all, the element's own click().
     */
    private static void click(Context c, Job job, Tab tab, JSONObject args) {
        JSONObject clicked = new JSONObject();
        put(clicked, "done", true);
        PageWait wait = new PageWait(job, tab, navigated -> replyAct(job, tab, clicked, navigated));
        put(args, "op", "locate");
        script(c, tab, args, false, job, res -> {
            if (failed(job, res)) {
                wait.cancel();
                return;
            }
            float x = (float) res.optDouble("x", -1);
            float y = (float) res.optDouble("y", -1);
            if (res.optBoolean("hit") && canTouch(tab, x, y)) {
                tap(tab, x, y, () -> wait.arm(NAV_START_MS));
                return;
            }
            put(args, "op", "click");
            script(c, tab, args, false, job, res2 -> {
                if (failed(job, res2)) {
                    wait.cancel();
                    return;
                }
                wait.arm(NAV_START_MS);
            });
        });
    }

    private static boolean canTouch(Tab tab, float x, float y) {
        View view = tab.view;
        return !tab.isBackground() && tab.isFront() && !tab.activity.isInPictureInPictureMode()
                && view.isAttachedToWindow() && view.isShown()
                && x >= 0 && y >= 0 && x < view.getWidth() && y < view.getHeight();
    }

    private static void tap(Tab tab, float x, float y, Runnable then) {
        long down = SystemClock.uptimeMillis();
        touch(tab.view, down, down, MotionEvent.ACTION_DOWN, x, y);
        sMain.postDelayed(() -> {
            if (Tabs.isLive(tab)) {
                touch(tab.view, down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y);
            }
            then.run();
        }, TAP_MS);
    }

    private static void touch(View view, long down, long time, int action, float x, float y) {
        MotionEvent.PointerProperties props = new MotionEvent.PointerProperties();
        props.id = 0;
        props.toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.x = x;
        coords.y = y;
        coords.pressure = 1f;
        coords.size = 1f;
        MotionEvent event = MotionEvent.obtain(down, time, action, 1,
                new MotionEvent.PointerProperties[]{props},
                new MotionEvent.PointerCoords[]{coords},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        view.dispatchTouchEvent(event);
        event.recycle();
    }

    private static void replyAct(Job job, Tab tab, JSONObject res, boolean navigated) {
        JSONObject o = new JSONObject();
        put(o, "done", res != null && res.optBoolean("done"));
        put(o, "navigated", navigated);
        put(o, "title", nz(tab.view.getTitle()));
        put(o, "url", nz(tab.view.getUrl()));
        String note = res != null ? res.optString("note") : "";
        if (!note.isEmpty()) {
            put(o, "note", note);
        }
        job.reply(o);
    }

    // Media

    private static void media(Context c, Job job) {
        Tab tab = target(job);
        if (tab == null || !javascript(tab, job)) {
            return;
        }
        String action = str(job.req, "action");
        if (!action.equals("play") && !action.equals("pause") && !action.equals("seek")) {
            job.fail("unknown action");
            return;
        }
        JSONObject args = new JSONObject();
        put(args, "op", "media");
        put(args, "action", action);
        if (action.equals("seek")) {
            double seconds = job.req.optDouble("seconds", Double.NaN);
            if (Double.isNaN(seconds) || seconds < 0) {
                job.fail("seconds missing");
                return;
            }
            put(args, "seconds", seconds);
        }
        script(c, tab, args, false, job, res -> {
            if (failed(job, res)) {
                return;
            }
            if (!action.equals("play") || res.optBoolean("playing")) {
                replyMedia(job, action, res);
                return;
            }
            sMain.postDelayed(() -> mediaCheck(c, job, tab, true), MEDIA_SETTLE_MS);
        });
    }

    private static void mediaCheck(Context c, Job job, Tab tab, boolean mayUnlock) {
        if (job.isDone()) {
            return;
        }
        if (!Tabs.isLive(tab)) {
            job.fail("tab closed");
            return;
        }
        JSONObject args = new JSONObject();
        put(args, "op", "mstate");
        script(c, tab, args, false, job, res -> {
            if (failed(job, res)) {
                return;
            }
            if (res.optBoolean("playing") || !mayUnlock || !res.optBoolean("blocked")) {
                replyMedia(job, "play", res);
                return;
            }
            // The page wanted a touch before playing. The user asked the
            // assistant to play, so for a moment the WebView does not insist.
            WebSettings settings = tab.view.getSettings();
            boolean before = settings.getMediaPlaybackRequiresUserGesture();
            settings.setMediaPlaybackRequiresUserGesture(false);
            sMain.postDelayed(() -> {
                if (Tabs.isLive(tab)) {
                    settings.setMediaPlaybackRequiresUserGesture(before);
                }
            }, MEDIA_UNLOCK_MS);
            JSONObject again = new JSONObject();
            put(again, "op", "media");
            put(again, "action", "play");
            sMain.postDelayed(() -> {
                if (job.isDone() || !Tabs.isLive(tab)) {
                    return;
                }
                script(c, tab, again, false, job, res2 -> {
                    if (failed(job, res2)) {
                        return;
                    }
                    sMain.postDelayed(() -> mediaCheck(c, job, tab, false), MEDIA_SETTLE_MS);
                });
            }, 200);
        });
    }

    private static void replyMedia(Job job, String action, JSONObject res) {
        boolean playing = res.optBoolean("playing");
        JSONObject o = new JSONObject();
        put(o, "done", action.equals("play") ? playing
                : action.equals("pause") ? !playing : res.optBoolean("done"));
        put(o, "playing", playing);
        put(o, "position", res.optDouble("position", 0));
        Object duration = res.opt("duration");
        put(o, "duration", duration != null ? duration : JSONObject.NULL);
        job.reply(o);
    }

    // The page script

    private static boolean javascript(Tab tab, Job job) {
        if (!tab.view.getSettings().getJavaScriptEnabled()) {
            job.fail("javascript is off in this tab");
            return false;
        }
        return true;
    }

    /** True if there is no usable answer; the job then fails with the script's error. */
    private static boolean failed(Job job, JSONObject res) {
        if (res == null) {
            job.fail("the page did not answer");
            return true;
        }
        String error = res.optString("error");
        if (!error.isEmpty()) {
            job.fail(error);
            return true;
        }
        return false;
    }

    /**
     * Runs browser_control.js with args in the tab's main frame; reader adds
     * Readability, the reader view's library, for the text. Both stay local
     * to the call: nothing is left on the page's window but the marks.
     */
    private static void script(Context c, Tab tab, JSONObject args, boolean reader, Job job,
                               Consumer<JSONObject> result) {
        if (!Tabs.isLive(tab)) {
            job.fail("tab closed");
            return;
        }
        StringBuilder js = new StringBuilder("(function(){var module,exports,R=null;");
        if (reader) {
            js.append(readability(c)).append("\n;R=typeof Readability=='function'?Readability:null;");
        }
        js.append("\nreturn (").append(control(c)).append("\n)(").append(args.toString())
                .append(",R);})()");
        tab.view.evaluateJavascript(js.toString(), value -> {
            if (job.isDone()) {
                return;
            }
            try {
                result.accept(parse(value));
            } catch (RuntimeException e) {
                Log.w(TAG, "Command failed: " + e.getClass().getSimpleName());
                job.fail("internal error");
            }
        });
    }

    private static JSONObject parse(String value) {
        if (value == null) {
            return null;
        }
        try {
            Object o = new JSONTokener(value).nextValue();
            return o instanceof JSONObject ? (JSONObject) o : null;
        } catch (JSONException e) {
            return null;
        }
    }

    private static String control(Context c) {
        if (sControl == null) {
            String s = raw(c, R.raw.browser_control).trim();
            // An expression is pasted around it; a closing semicolon would end it.
            while (s.endsWith(";")) {
                s = s.substring(0, s.length() - 1).trim();
            }
            sControl = s;
        }
        return sControl;
    }

    private static String readability(Context c) {
        if (sReadability == null) {
            sReadability = raw(c, R.raw.readability);
        }
        return sReadability;
    }

    private static String raw(Context c, int id) {
        try (InputStream in = c.getResources().openRawResource(id)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
            return out.toString("UTF-8");
        } catch (IOException e) {
            return "";
        }
    }

    // Waiting for pages

    /**
     * Follows the loads of a tab: whether a navigation starts, and when it
     * has loaded. It listens from the start, so that a navigation the script
     * itself set off is not missed; the clock only runs once armed.
     */
    private static final class PageWait implements WebViewExt.PageListener {
        private final Job mJob;
        private final Tab mTab;
        private final Consumer<Boolean> mDone;
        private final String mUrlBefore;
        private final Runnable mTimer = this::end;
        private boolean mArmed;
        private boolean mStarted;
        private boolean mNavigated;
        private boolean mLoaded;
        private boolean mEnded;

        PageWait(Job job, Tab tab, Consumer<Boolean> done) {
            mJob = job;
            mTab = tab;
            mDone = done;
            mUrlBefore = tab.view.getUrl();
            tab.view.addPageListener(this);
        }

        /** startMs: how long a navigation may take to start; its load may take the rest. */
        void arm(long startMs) {
            if (mEnded) {
                return;
            }
            mArmed = true;
            if (mStarted && mLoaded) {
                end();
            } else if (mStarted) {
                schedule(mJob.remaining());
            } else if (mNavigated) {
                schedule(Math.min(HISTORY_SETTLE_MS, mJob.remaining()));
            } else {
                schedule(Math.min(startMs, mJob.remaining()));
            }
        }

        void cancel() {
            mEnded = true;
            detach();
        }

        @Override
        public void onPageEvent(int event, String url, int progress) {
            if (mEnded) {
                return;
            }
            switch (event) {
                case WebViewExt.PAGE_STARTED:
                    mStarted = true;
                    mNavigated = true;
                    mLoaded = false;
                    if (mArmed) {
                        schedule(mJob.remaining());
                    }
                    break;
                case WebViewExt.PAGE_HISTORY:
                    mNavigated = true;
                    if (mArmed && !mStarted) {
                        schedule(Math.min(HISTORY_SETTLE_MS, mJob.remaining()));
                    }
                    break;
                case WebViewExt.PAGE_FINISHED:
                    if (mStarted) {
                        loaded();
                    }
                    break;
                case WebViewExt.PAGE_PROGRESS:
                    if (mStarted && progress >= 100) {
                        loaded();
                    }
                    break;
            }
        }

        private void loaded() {
            mLoaded = true;
            if (mArmed) {
                end();
            }
        }

        private void schedule(long ms) {
            sMain.removeCallbacks(mTimer);
            sMain.postDelayed(mTimer, ms);
        }

        private void detach() {
            sMain.removeCallbacks(mTimer);
            mTab.view.removePageListener(this);
        }

        private void end() {
            if (mEnded) {
                return;
            }
            mEnded = true;
            detach();
            if (mJob.isDone()) {
                return;
            }
            if (!Tabs.isLive(mTab)) {
                mJob.fail("tab closed");
                return;
            }
            boolean navigated = mNavigated || !TextUtils.equals(mUrlBefore, mTab.view.getUrl());
            try {
                mDone.accept(navigated);
            } catch (RuntimeException e) {
                Log.w(TAG, "Command failed: " + e.getClass().getSimpleName());
                mJob.fail("internal error");
            }
        }
    }

    // Helpers

    /** The page fields of an answer: title, url, loading, and the tab if asked for. */
    private static JSONObject page(Tab tab, boolean withTab) {
        JSONObject o = new JSONObject();
        if (withTab) {
            put(o, "tab", tab.id);
        }
        put(o, "title", nz(tab.view.getTitle()));
        put(o, "url", nz(tab.view.getUrl()));
        put(o, "loading", tab.view.isLoading());
        return o;
    }

    /** A string field; "" if missing or null. */
    private static String str(JSONObject o, String key) {
        return o.isNull(key) ? "" : o.optString(key);
    }

    private static String nz(String s) {
        return s != null ? s : "";
    }

    private static void put(JSONObject o, String key, Object value) {
        try {
            o.put(key, value);
        } catch (JSONException ignored) {
            // Only for NaN and infinite numbers, which are not put here.
        }
    }
}
