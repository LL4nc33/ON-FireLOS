/*
 * Copyright (C) 2026 The ON-FireLOS Project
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
package org.lineageos.jelly.webapp;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.util.Log;
import android.webkit.WebSettings;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * ON-FireLOS: the web apps a new installation starts with - YouTube.
 *
 * Decided once, at the first boot the browser sees: a new installation is one whose setup
 * wizard has not finished yet and whose browser has stored nothing. An empty store alone
 * was not enough - an update of an installation without web apps looked new too. Then they
 * are set up as soon as there is a network, the same way as one installed by hand: the
 * site's name and icons, the same key, so an app installed by hand later is not a second
 * one. Done only once the launcher has pinned it (checked a minute later, at most
 * MAX_TRIES times). Afterwards, never again: removed by the user, they stay removed.
 */
public final class WebAppPresets {
    private static final String TAG = "WebAppPresets";
    private static final String PREFS = "webapp_presets";
    private static final String DECIDED = "decided";
    private static final String DONE = "done";
    private static final String TRIES = "tries";
    private static final int MAX_TRIES = 5;
    private static final int JOB_ID = 0x0F1E;
    private static final String[][] PRESETS = {
        // start address, name, theme colour
        { "https://m.youtube.com/", "YouTube", "#0f0f0f" },
    };

    private WebAppPresets() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** At boot: decide once whether this is a new installation; if so, wait for a network. */
    public static class BootReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            SharedPreferences p = prefs(context);
            if (!p.getBoolean(DECIDED, false)) {
                boolean fresh = Settings.Secure.getInt(context.getContentResolver(),
                        Settings.Secure.USER_SETUP_COMPLETE, 0) == 0
                        && context.getSharedPreferences("webapps", Context.MODE_PRIVATE)
                                .getAll().isEmpty();
                p.edit().putBoolean(DECIDED, true).putBoolean(DONE, !fresh).apply();
            }
            if (!p.getBoolean(DONE, true)) {
                schedule(context);
            } else {
                forgetPublished(context);
            }
        }
    }

    /**
     * Once done, no preset stays published as a dynamic shortcut: it would show in the
     * browser's own long-press menu and outlive an uninstall. Builds up to 1.29 left it
     * there; a pinned one is not touched by this.
     */
    private static void forgetPublished(Context context) {
        for (String[] preset : PRESETS) {
            try {
                WebAppStore.forgetDynamic(context, WebAppManifest.fromPage(new JSONObject()
                        .put("name", preset[1]).put("theme", preset[2]), preset[0]).getKey());
            } catch (JSONException e) {
                // A constant preset; cannot happen.
            }
        }
    }

    static void schedule(Context context) {
        JobScheduler js = context.getSystemService(JobScheduler.class);
        if (js == null) {
            return;
        }
        js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(context, Job.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .setBackoffCriteria(60 * 1000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build());
    }

    /** Fetches the icons and installs; tried again later without a network or an icon. */
    public static class Job extends JobService {
        @Override
        public boolean onStartJob(JobParameters params) {
            final Context context = getApplicationContext();
            if (prefs(context).getBoolean(DONE, true)) {
                return false;
            }
            install(context, 0, params, this);
            return true;
        }

        @Override
        public boolean onStopJob(JobParameters params) {
            return true;
        }
    }

    private static void install(Context context, int index, JobParameters params, Job job) {
        if (index >= PRESETS.length) {
            prefs(context).edit().putBoolean(DONE, true).apply();
            job.jobFinished(params, false);
            return;
        }
        final String[] preset = PRESETS[index];
        final WebAppManifest manifest;
        try {
            manifest = WebAppManifest.fromPage(new JSONObject()
                    .put("name", preset[1]).put("theme", preset[2]), preset[0]);
        } catch (JSONException e) {
            install(context, index + 1, params, job);
            return;
        }
        if (WebAppStore.isPinned(context, manifest.getKey())) {
            WebAppStore.forgetDynamic(context, manifest.getKey());
            install(context, index + 1, params, job);
            return;
        }
        // Not pinned yet: a try that did not end on the home screen counts.
        final SharedPreferences p = prefs(context);
        final int tries = p.getInt(TRIES, 0);
        if (tries >= MAX_TRIES) {
            Log.w(TAG, "Not pinned, given up: " + preset[0]);
            WebAppStore.forgetDynamic(context, manifest.getKey());
            install(context, index + 1, params, job);
            return;
        }
        WebAppDetector.loadIcon(manifest, WebSettings.getDefaultUserAgent(context), icon -> {
            if (icon == null) {
                // No network after all, or the site did not answer: later.
                job.jobFinished(params, true);
                return;
            }
            p.edit().putInt(TRIES, tries + 1).apply();
            if (!WebAppStore.install(context, manifest, icon.bitmap, icon.maskable)) {
                Log.w(TAG, "Not installed: " + preset[0]);
            }
            // Back after the backoff to see whether the launcher pinned it.
            job.jobFinished(params, true);
        });
    }
}
