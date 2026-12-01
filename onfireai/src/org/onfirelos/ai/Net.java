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

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.SystemClock;
import android.util.Log;

/** Waiting out a Wi-Fi that drops for a few seconds instead of failing at once. */
final class Net {

    private static final String TAG = "ONFireAI";

    /** How long a Wi-Fi reconnect takes on this tablet: 3 to 5 s, measured. */
    static final long RECONNECT_MS = 8000;

    private Net() {
    }

    static boolean connected(Context context) {
        final ConnectivityManager cm = (ConnectivityManager)
                context.getSystemService(Context.CONNECTIVITY_SERVICE);
        final NetworkInfo info = cm == null ? null : cm.getActiveNetworkInfo();
        return info != null && info.isConnected();
    }

    /**
     * Waits until the tablet has a network again, at most {@code maxMs}. A short pause even
     * when it seems connected: the connection that just failed may be on its way down.
     */
    static void await(Context context, long maxMs) {
        SystemClock.sleep(400);
        final long end = SystemClock.elapsedRealtime() + maxMs;
        boolean waited = false;
        while (!connected(context) && SystemClock.elapsedRealtime() < end) {
            waited = true;
            SystemClock.sleep(250);
        }
        if (waited) {
            Log.i(TAG, "network back: " + connected(context));
            // The address and routes come a moment after "connected".
            SystemClock.sleep(300);
        }
    }
}
