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

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Each look (every 15 minutes by day): whether there is something to say by itself (see Proactive). */
public class ProactiveReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent.hasExtra("trial_lat")) {
            Proactive.trial(context.getApplicationContext(),
                    Double.parseDouble(intent.getStringExtra("trial_lat")),
                    Double.parseDouble(intent.getStringExtra("trial_lon")));
            return;
        }
        // The next look first: should this one die on the way (killed, a slow network), the
        // chain goes on.
        Proactive.schedule(context.getApplicationContext());
        final PendingResult pending = goAsync();
        Proactive.check(context.getApplicationContext(), pending::finish);
    }
}
