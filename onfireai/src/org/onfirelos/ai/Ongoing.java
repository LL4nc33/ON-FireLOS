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

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The one quiet notification for everything ON-FireAI keeps running in the background (the
 * wake word, the doorbell): Android wants one per service, the shade shows one. It also heads
 * the group the other cards (radio, sounds, wake-up, reminders) belong to. Both
 * services start in the foreground with the same id; Android keeps it while either still
 * runs, and whichever is left posts it again with what it still does.
 */
final class Ongoing {

    static final int ID = 7;
    /** All of ON-FireAI's cards, as one entry in the shade that opens up. */
    static final String GROUP = "onfireai";
    private static final String CHANNEL = "background";

    private Ongoing() {
    }

    static Notification build(Context context) {
        final NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CHANNEL) == null) {
            // The channels of the time each service had its own card.
            nm.deleteNotificationChannel("wake_word");
            nm.deleteNotificationChannel("home_watch");
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,
                    context.getString(R.string.background_channel),
                    NotificationManager.IMPORTANCE_MIN));
        }
        final List<String> parts = new ArrayList<>();
        if (WakeWord.running()) {
            parts.add(context.getString(R.string.wake_listening, WakeWord.word(context)));
        }
        if (HomeWatch.running()) {
            parts.add(context.getString(R.string.doorbell_watching));
        }
        final StringBuilder title = new StringBuilder();
        for (String p : parts) {
            if (title.length() > 0) {
                // "Hört auf „Alexa“, wartet auf die Türklingel"
                title.append(", ").append(p.substring(0, 1).toLowerCase(Locale.getDefault()))
                        .append(p.substring(1));
            } else {
                title.append(p);
            }
        }
        final PendingIntent settings = PendingIntent.getActivity(context, 0,
                new Intent(context, SettingsActivity.class), PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_settings_tile)
                // It heads the group: with a radio or a reminder beside it the shade shows
                // one ON-FireAI entry. The others still sound and pop up themselves.
                .setGroup(GROUP)
                .setGroupSummary(true)
                .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
                .setContentTitle(title.length() > 0 ? title : context.getString(R.string.app_name))
                .setContentIntent(settings)
                .setOngoing(true)
                .build();
    }

    /** After one of the services came or went: the card says what still runs. */
    static void refresh(Context context) {
        if (WakeWord.running() || HomeWatch.running()) {
            context.getSystemService(NotificationManager.class).notify(ID, build(context));
        }
    }
}
