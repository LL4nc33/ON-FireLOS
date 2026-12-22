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

package org.onfirelos.ai;

import static org.onfirelos.ai.Prefs.TAG;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.text.TextUtils;

/**
 * On each start: the wake word as the user set it; after an update of this app (or of its APK
 * in a ROM update): the screen agent too, if the user had it on. Once,
 * on the first start: ON-FireAI becomes the assistant (long press on home) if no other is
 * chosen; later choices of the user stay as they are.
 */
public class BootReceiver extends BroadcastReceiver {

    private static final String APK_STATE = "apk_state";

    /**
     * True once per change of this app's APK or of the ROM, false on first record. The APK's
     * lastUpdateTime alone misses a ROM update: apps in the system image all carry the build's
     * fixed time (2009-01-01), so the build fingerprint, new with every build, counts too.
     */
    private static boolean apkChangedSinceLastBoot(Context context) {
        long time;
        try {
            time = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return false;
        }
        final String now = time + "|" + android.os.Build.FINGERPRINT;
        final android.content.SharedPreferences p = Prefs.get(context);
        final String seen = p.getString(APK_STATE, "");
        if (seen.equals(now)) {
            return false;
        }
        p.edit().putString(APK_STATE, now).apply();
        return !seen.isEmpty();
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        final String action = String.valueOf(intent.getAction());
        // Alarms do not outlast a restart or an update; the reminders do. A routine at
        // 7:00 is meant in the time zone one is in now.
        // Each on its own: one that fails does not keep the others from their alarms.
        final Runnable[] steps = {
            () -> Reminders.rescheduleAll(context),
            () -> Routines.scheduleAll(context),
            () -> Wakeup.scheduleAll(context),
            () -> Wakeup.restore(context),
            () -> Sounds.restore(context),
            () -> Proactive.schedule(context),
            () -> Ambient.becomeDefault(context),
            () -> HomeWatch.apply(context),
            () -> ModelStore.loadLaterIfUsed(context),
        };
        for (Runnable step : steps) {
            try {
                step.run();
            } catch (RuntimeException e) {
                android.util.Log.w(TAG, "after start", e);
            }
        }
        if (Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action)) {
            return;
        }
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                && !EnabledReceiver.ACTION.equals(action)) {
            return;
        }
        WakeWord.apply(context);
        // An update of the app takes the screen agent off Android's list; what the user
        // turned on stays on. Only then: turned off on Android's own page, it stays off.
        // A ROM update or a new copy in /system is no MY_PACKAGE_REPLACED, so a boot after
        // the APK or the ROM changed counts as an update too.
        // Always recorded, so an update seen once is not taken for a new one later.
        final boolean apkChanged = apkChangedSinceLastBoot(context);
        if ((Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction()) || apkChanged)
                && Prefs.flag(context, Prefs.SCREEN, false)
                && !ScreenAgent.enabled(context)) {
            ScreenAgent.setEnabled(context, true);
        }
        if (Prefs.flag(context, Prefs.ASSISTANT_SET, false)) {
            return;
        }
        final String assistant = Settings.Secure.getString(context.getContentResolver(),
                "assistant");
        final String voice = Settings.Secure.getString(context.getContentResolver(),
                "voice_interaction_service");
        if (TextUtils.isEmpty(assistant) && TextUtils.isEmpty(voice)) {
            SettingsActivity.setAssistant(context, true);
        } else {
            Prefs.put(context, Prefs.ASSISTANT_SET, true);
        }
    }
}
