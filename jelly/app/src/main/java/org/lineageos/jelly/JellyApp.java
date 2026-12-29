/*
 * Copyright (C) 2018 The LineageOS Project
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
package org.lineageos.jelly;

import android.app.Application;
import android.content.SharedPreferences;
import android.app.Activity;
import android.app.ActivityManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;

import org.lineageos.jelly.utils.NetworkSecurityPolicyUtils;
import org.lineageos.jelly.utils.PrefsUtils;
import org.lineageos.jelly.webapp.WebAppActivity;
import org.lineageos.jelly.webview.ContentBlocker;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.WeakHashMap;

public class JellyApp extends Application {

    // Held here: SharedPreferences keeps its listeners only weakly.
    private final SharedPreferences.OnSharedPreferenceChangeListener mPrefListener =
            (prefs, key) -> {
                if (PrefsUtils.KEY_CONTENT_BLOCKER.equals(key)) {
                    ContentBlocker.setEnabled(PrefsUtils.getContentBlocker(this));
                }
            };

    // The windows that are alive: tabs and web apps.
    private final Set<Activity> mWindows = Collections.newSetFromMap(new WeakHashMap<>());
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    /**
     * Android lists only so many windows of one kind (android:maxRecents, 8 unless set)
     * and takes the oldest off its list when one more opens, without closing it. Such a
     * window is in no overview any more, so nobody can go back to it or close it, while
     * its page lives on: a stream or a call in it kept running unseen. Whatever the
     * system no longer lists is closed here.
     */
    private void closeLostWindows(Activity opened) {
        final Set<Integer> listed = new HashSet<>();
        for (ActivityManager.AppTask task
                : getSystemService(ActivityManager.class).getAppTasks()) {
            try {
                listed.add(task.getTaskInfo().persistentId);
            } catch (RuntimeException e) {
                // Removed meanwhile.
            }
        }
        // Only on a list that is known to be right: it has the window just opened.
        if (opened.isFinishing() || opened.isDestroyed()
                || !listed.contains(opened.getTaskId())) {
            return;
        }
        for (Activity window : new ArrayList<>(mWindows)) {
            if (window != opened && !window.isFinishing() && !window.isDestroyed()
                    && !listed.contains(window.getTaskId())) {
                window.finishAndRemoveTask();
            }
        }
    }

    private final ActivityLifecycleCallbacks mWindowWatch = new ActivityLifecycleCallbacks() {
        @Override
        public void onActivityCreated(Activity activity, Bundle state) {
            if (activity instanceof MainActivity || activity instanceof WebAppActivity) {
                mWindows.add(activity);
                // After the system has put the new window on its list.
                mHandler.postDelayed(() -> closeLostWindows(activity), 1000);
            }
        }

        @Override
        public void onActivityDestroyed(Activity activity) {
            mWindows.remove(activity);
        }

        @Override
        public void onActivityStarted(Activity activity) {
        }

        @Override
        public void onActivityResumed(Activity activity) {
        }

        @Override
        public void onActivityPaused(Activity activity) {
        }

        @Override
        public void onActivityStopped(Activity activity) {
        }

        @Override
        public void onActivitySaveInstanceState(Activity activity, Bundle state) {
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        registerActivityLifecycleCallbacks(mWindowWatch);

        setClearTextTrafficConfig();

        ContentBlocker.setEnabled(PrefsUtils.getContentBlocker(this));
        ContentBlocker.init(this);
        PreferenceManager.getDefaultSharedPreferences(this)
                .registerOnSharedPreferenceChangeListener(mPrefListener);
    }

    private void setClearTextTrafficConfig() {
        if (!NetworkSecurityPolicyUtils.isSupported()) {
            return;
        }

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        boolean isPermitted = prefs.getBoolean("key_clear_text_traffic", true);
        NetworkSecurityPolicyUtils.setCleartextTrafficPermitted(isPermitted);
    }
}
