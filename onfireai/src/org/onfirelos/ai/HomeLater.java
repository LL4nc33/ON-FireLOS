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

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONObject;

import java.io.IOException;

/**
 * A Home Assistant call for later: "Licht in 10 Minuten aus". It was asked about (if it
 * had to be) when it was set; at its time it runs as it was then. Kept by the alarm
 * manager only, so a restart of the tablet in between drops it.
 */
public class HomeLater extends BroadcastReceiver {

    private static final String TAG = "ONFireAI";
    private static final String DOMAIN = "domain";
    private static final String SERVICE = "service";
    private static final String DATA = "data";

    static void schedule(Context context, String domain, String service, JSONObject data,
            int minutes) {
        final Intent intent = new Intent(context, HomeLater.class)
                .putExtra(DOMAIN, domain).putExtra(SERVICE, service)
                .putExtra(DATA, data.toString());
        // Each its own: two lights later must not replace each other.
        final int code = (int) (SystemClock.elapsedRealtime() & 0x7fffffff);
        final PendingIntent pending = PendingIntent.getBroadcast(context, code, intent,
                PendingIntent.FLAG_ONE_SHOT);
        context.getSystemService(AlarmManager.class).setExactAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + minutes * 60_000L, pending);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        final String domain = intent.getStringExtra(DOMAIN);
        final String service = intent.getStringExtra(SERVICE);
        final String data = intent.getStringExtra(DATA);
        if (domain == null || service == null || data == null) {
            return;
        }
        final PendingResult result = goAsync();
        final PowerManager.WakeLock lock = context.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ONFireAI:home");
        lock.acquire(30_000);
        new Thread(() -> {
            try {
                HomeAssistant.callNow(context, domain, service, data);
                Log.i(TAG, "home later: " + domain + "." + service);
            } catch (IOException e) {
                Log.w(TAG, "home later: " + e.getMessage());
            } finally {
                lock.release();
                result.finish();
            }
        }).start();
    }
}
