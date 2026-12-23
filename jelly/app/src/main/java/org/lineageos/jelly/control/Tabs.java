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

import android.app.ActivityManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.View;

import org.lineageos.jelly.webapp.WebAppActivity;
import org.lineageos.jelly.webview.WebViewExt;
import org.lineageos.jelly.webview.WebViewExtActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The browser windows the assistant can control, and its hidden tab.
 *
 * Every window (MainActivity, WebAppActivity) is a task of its own, so the
 * task id names a tab: "t" + id. It stays when the window is rebuilt after a
 * lost renderer, which sets up a new WebView in the same task. The windows
 * report in from WebViewExt (set up, released) and WebViewExtActivity
 * (resumed, paused). Main thread only.
 */
public final class Tabs {

    static final String BACKGROUND = "bg";
    /** The hidden tab goes once it has not been used for this long. */
    private static final long BACKGROUND_IDLE_MS = 5 * 60 * 1000;

    static final class Tab {
        final String id;
        final WebViewExt view;
        /** Null for the hidden tab. */
        final WebViewExtActivity activity;
        final boolean incognito;
        final boolean webapp;
        long lastUsed;
        /** Marks of the last read of elements (browser_control.js). */
        String token;

        Tab(String id, WebViewExt view, WebViewExtActivity activity, boolean incognito,
            boolean webapp) {
            this.id = id;
            this.view = view;
            this.activity = activity;
            this.incognito = incognito;
            this.webapp = webapp;
            lastUsed = SystemClock.uptimeMillis();
        }

        boolean isBackground() {
            return activity == null;
        }

        boolean isFront() {
            return activity != null && activity == sFront;
        }
    }

    private static final String TAG = "BrowserControl";
    private static final List<Tab> sTabs = new ArrayList<>();
    private static final List<Consumer<Tab>> sListeners = new ArrayList<>();
    private static final Handler sMain = new Handler(Looper.getMainLooper());
    private static final Runnable sIdle = Tabs::releaseBackground;
    private static WebViewExtActivity sFront;
    private static Tab sBackground;

    private Tabs() {
    }

    /** A window has set up its WebView (WebViewExt.init). */
    public static void register(WebViewExtActivity activity, WebViewExt view, boolean incognito) {
        Tab tab = new Tab("t" + activity.getTaskId(), view, activity, incognito,
                activity instanceof WebAppActivity);
        sTabs.add(tab);
        for (Consumer<Tab> listener : new ArrayList<>(sListeners)) {
            // Called from the window's onCreate: a failure here must not take it down.
            try {
                listener.accept(tab);
            } catch (RuntimeException e) {
                Log.w(TAG, "Tab listener failed: " + e.getClass().getSimpleName());
            }
        }
    }

    /** A WebView is gone (WebViewExt.release); also the hidden one. */
    public static void unregister(WebViewExt view) {
        for (int i = sTabs.size() - 1; i >= 0; i--) {
            if (sTabs.get(i).view == view) {
                sTabs.remove(i);
            }
        }
        if (sBackground != null && sBackground.view == view) {
            sBackground = null;
            sMain.removeCallbacks(sIdle);
        }
    }

    public static void resumed(WebViewExtActivity activity) {
        sFront = activity;
        long now = SystemClock.uptimeMillis();
        for (Tab tab : sTabs) {
            if (tab.activity == activity) {
                tab.lastUsed = now;
            }
        }
    }

    public static void paused(WebViewExtActivity activity) {
        if (sFront == activity) {
            sFront = null;
        }
    }

    /** Told of every window set up from now on, until removed. */
    static void addListener(Consumer<Tab> listener) {
        sListeners.add(listener);
    }

    static void removeListener(Consumer<Tab> listener) {
        sListeners.remove(listener);
    }

    private static boolean usable(Tab tab) {
        return tab.activity != null && !tab.activity.isFinishing() && !tab.activity.isDestroyed();
    }

    /** The windows, most recently used first; a rebuilt one only once. */
    static List<Tab> list() {
        List<Tab> out = new ArrayList<>();
        for (int i = sTabs.size() - 1; i >= 0; i--) {
            Tab tab = sTabs.get(i);
            if (!usable(tab) || find(tab.id) != tab) {
                continue;
            }
            int at = 0;
            while (at < out.size() && out.get(at).lastUsed >= tab.lastUsed) {
                at++;
            }
            out.add(at, tab);
        }
        return out;
    }

    /** The window with this id; the newest if it was rebuilt. */
    static Tab find(String id) {
        for (int i = sTabs.size() - 1; i >= 0; i--) {
            Tab tab = sTabs.get(i);
            if (tab.id.equals(id) && usable(tab)) {
                return tab;
            }
        }
        return null;
    }

    /** The window in front, else the one used last; null if there is none. */
    static Tab defaultTab() {
        Tab best = null;
        for (Tab tab : list()) {
            if (tab.isFront()) {
                return tab;
            }
            if (best == null || tab.lastUsed > best.lastUsed) {
                best = tab;
            }
        }
        return best;
    }

    static boolean isLive(Tab tab) {
        return tab == sBackground || (sTabs.contains(tab) && usable(tab));
    }

    static void touch(Tab tab) {
        tab.lastUsed = SystemClock.uptimeMillis();
        if (tab == sBackground) {
            sMain.removeCallbacks(sIdle);
            sMain.postDelayed(sIdle, BACKGROUND_IDLE_MS);
        }
    }

    /** Brings a window to the front. */
    static void toFront(Context context, Tab tab) {
        if (tab.activity == null || tab.isFront()) {
            return;
        }
        try {
            context.getSystemService(ActivityManager.class)
                    .moveTaskToFront(tab.activity.getTaskId(), 0);
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot bring a tab to the front: " + e.getClass().getSimpleName());
        }
    }

    /**
     * The hidden tab, created on first use if create is set. A WebView of
     * the app, never attached to a window; it is given the screen's size so
     * that pages lay out as on screen - with no size every element would
     * count as invisible.
     */
    static Tab background(Context context, boolean create) {
        if (sBackground == null && create) {
            Context app = context.getApplicationContext();
            WebViewExt view = new WebViewExt(app);
            view.initBackground(Tabs::releaseBackground);
            DisplayMetrics dm = app.getResources().getDisplayMetrics();
            view.measure(View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.EXACTLY));
            view.layout(0, 0, dm.widthPixels, dm.heightPixels);
            sBackground = new Tab(BACKGROUND, view, null, false, false);
        }
        if (sBackground != null) {
            touch(sBackground);
        }
        return sBackground;
    }

    /** Destroys the hidden tab: unused for a while, closed, or its renderer died. */
    static void releaseBackground() {
        sMain.removeCallbacks(sIdle);
        Tab tab = sBackground;
        sBackground = null;
        if (tab != null) {
            tab.view.release(true);
        }
    }
}
