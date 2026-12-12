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

import android.Manifest;
import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.CalendarContract;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * ON-FireAI speaks up by itself, like a person in the room would: an appointment about to
 * begin, an official weather warning, rain on its way. Every 15 minutes it looks; it says
 * each thing once, after its chime, and keeps quiet at night, with "do not disturb" and in
 * the middle of a conversation.
 */
final class Proactive {

    private static final long EVERY = 15 * 60 * 1000L;
    /**
     * An appointment is said when it begins within this time: longer than the 15 minutes
     * between two looks, which the system may stretch to some 25.
     */
    private static final long SOON = 30 * 60 * 1000L;
    /** Rain is said once in this time at the most. */
    private static final long RAIN_AGAIN = 3 * 3600 * 1000L;
    private static final int QUIET_FROM = 22;
    private static final int QUIET_UNTIL = 7;

    private Proactive() {
    }

    /**
     * The next look, from now on (after a start, an update, a change, at the start of each
     * look): at the next quarter hour, at night not before 7:00, and none while there is
     * nothing it may say. One alarm at a time instead of a repeating one, so the night and
     * switched-off news do not wake the device every 15 minutes for nothing (measured
     * 2026-12-09: ON-FireAI held a third of all the time awake in standby).
     */
    static void schedule(Context context) {
        final AlarmManager alarms = context.getSystemService(AlarmManager.class);
        final PendingIntent pi = PendingIntent.getBroadcast(context, 0,
                new Intent(context, ProactiveReceiver.class), PendingIntent.FLAG_UPDATE_CURRENT);
        if (!wanted(context)) {
            alarms.cancel(pi);
            pi.cancel();
            return;
        }
        alarms.set(AlarmManager.RTC_WAKEUP, nextLook(System.currentTimeMillis()), pi);
    }

    /**
     * The same, for each start of the app: a force stop takes the app's alarms with it and
     * nothing else would set them again before the next restart. Asking whether the alarm is
     * still there does not work: the PendingIntent outlives a force stop on Android 9.
     * Setting it again is harmless, the time is the same quarter hour.
     */
    static void ensure(Context context) {
        try {
            schedule(context);
        } catch (RuntimeException e) {
            Log.w(TAG, "next look", e);
        }
    }

    /** Speaking on and at least one of the things to say. */
    private static boolean wanted(Context context) {
        return Prefs.flag(context, Prefs.SPEAK) && (Prefs.flag(context, Prefs.TELL_EVENTS)
                || Prefs.flag(context, Prefs.TELL_WARNINGS)
                || Prefs.flag(context, Prefs.TELL_RAIN));
    }

    /**
     * The next quarter hour (on the clock, where the system lines up other wake-ups too) at
     * least 5 minutes ahead, or 7:00 when that falls into the night.
     */
    static long nextLook(long now) {
        final Calendar at = Calendar.getInstance();
        at.setTimeInMillis(now + EVERY);
        at.set(Calendar.MINUTE, at.get(Calendar.MINUTE) / 15 * 15);
        at.set(Calendar.SECOND, 0);
        at.set(Calendar.MILLISECOND, 0);
        // A look the system held back for long: not the next one a minute later.
        if (at.getTimeInMillis() - now < 5 * 60 * 1000L) {
            at.add(Calendar.MINUTE, 15);
        }
        final int hour = at.get(Calendar.HOUR_OF_DAY);
        if (hour >= QUIET_FROM || hour < QUIET_UNTIL) {
            if (hour >= QUIET_FROM) {
                at.add(Calendar.DAY_OF_YEAR, 1);
            }
            at.set(Calendar.HOUR_OF_DAY, QUIET_UNTIL);
            at.set(Calendar.MINUTE, 0);
        }
        return at.getTimeInMillis();
    }

    /** Off the main thread: what there is to say now; said on the main thread. */
    static void check(Context context, Runnable finished) {
        new Thread(() -> {
            try {
                final List<String> say = news(context);
                if (!say.isEmpty()) {
                    final String text = String.join(" ", say);
                    Log.i(TAG, "said by itself: " + say.size() + " thing(s)");
                    new Handler(Looper.getMainLooper()).post(() ->
                            Session.get(context).announce(text));
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "speaking up", e);
            } finally {
                finished.run();
            }
        }, "ONFireAI-proactive").start();
    }

    /**
     * For a test from the computer (root only, the receiver is not exported): what would be
     * said about the next week's appointments and the weather at a place, written to the
     * log, said to no one, kept nowhere.
     */
    static void trial(Context context, double lat, double lon) {
        new Thread(() -> {
            for (String a : appointments(context, 7 * 24 * 3600 * 1000L, false)) {
                Log.i(TAG, "trial appointment: " + a);
            }
            for (String[] w : Warnings.spoken(context, lat, lon)) {
                Log.i(TAG, "trial warning " + w[0] + ": " + w[1]);
            }
            final long told = Prefs.get(context).getLong(Prefs.TOLD_RAIN, 0);
            Prefs.get(context).edit().remove(Prefs.TOLD_RAIN).commit();
            Log.i(TAG, "trial rain: " + rain(context, new double[] {lat, lon}));
            Prefs.get(context).edit().putLong(Prefs.TOLD_RAIN, told).apply();
        }, "ONFireAI-trial").start();
    }

    /** The things to say now, each once; empty when it is no time to speak. */
    static List<String> news(Context context) {
        final List<String> say = new ArrayList<>();
        if (!quietNow(context)) {
            if (Prefs.flag(context, Prefs.TELL_EVENTS)) {
                say.addAll(appointments(context, SOON, true));
            }
            final double[] point = home(context);
            if (point != null && Prefs.flag(context, Prefs.TELL_WARNINGS)) {
                say.addAll(warnings(context, point));
            }
            if (point != null && Prefs.flag(context, Prefs.TELL_RAIN)) {
                final String rain = rain(context, point);
                if (rain != null) {
                    say.add(rain);
                }
            }
        }
        return say;
    }

    /** Night, "do not disturb", speaking turned off, or ON-FireAI busy with the user. */
    private static boolean quietNow(Context context) {
        final int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        final NotificationManager nm = context.getSystemService(NotificationManager.class);
        return hour >= QUIET_FROM || hour < QUIET_UNTIL
                || nm.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL
                || !Prefs.flag(context, Prefs.SPEAK) || Session.working();
    }

    // ---------------------------------------------------------------- appointments

    /** Appointments beginning within the time ahead, not said yet; marked said if kept. */
    private static List<String> appointments(Context context, long ahead, boolean keep) {
        final List<String> say = new ArrayList<>();
        if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR)
                != PackageManager.PERMISSION_GRANTED) {
            return say;
        }
        final long now = System.currentTimeMillis();
        final Uri.Builder uri = CalendarContract.Instances.CONTENT_URI.buildUpon();
        ContentUris.appendId(uri, now);
        ContentUris.appendId(uri, now + ahead);
        final Set<String> told = told(context, Prefs.TOLD_EVENTS);
        try (Cursor c = context.getContentResolver().query(uri.build(), new String[] {
                CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY},
                null, null, CalendarContract.Instances.BEGIN + " ASC")) {
            while (c != null && c.moveToNext()) {
                final long begin = c.getLong(2);
                final String key = c.getLong(0) + ":" + begin;
                // Whole days have no moment to warn of; one begun already is no news.
                if (c.getInt(3) == 1 || begin < now || told.contains(key)) {
                    continue;
                }
                told.add(key);
                final int minutes = (int) Math.max(1, Math.round((begin - now) / 60_000.0));
                final String title = c.getString(1) == null ? "" : c.getString(1).trim();
                say.add(context.getResources().getQuantityString(R.plurals.tell_event, minutes,
                        minutes,
                        title.isEmpty() ? context.getString(R.string.tell_event_untitled)
                                : title));
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "speaking up: calendar " + e);
        }
        if (keep) {
            keep(context, Prefs.TOLD_EVENTS, told);
        }
        return say;
    }

    // ---------------------------------------------------------------- weather

    /** The home's coordinates: the place set, else the time zone's city. */
    private static double[] home(Context context) {
        final double[] point = new double[2];
        try {
            return Weather.locate(context, Weather.homePlace(context), point) == null ? null
                    : point;
        } catch (Exception e) {
            return null;
        }
    }

    private static List<String> warnings(Context context, double[] point) {
        final List<String> say = new ArrayList<>();
        final Set<String> told = told(context, Prefs.TOLD_WARNINGS);
        for (String[] w : Warnings.spoken(context, point[0], point[1])) {
            if (told.add(w[0])) {
                say.add(w[1]);
            }
        }
        keep(context, Prefs.TOLD_WARNINGS, told);
        return say;
    }

    /** "In about 30 minutes it starts to rain", when it is dry now; null otherwise. */
    private static String rain(Context context, double[] point) {
        final SharedPreferences p = Prefs.get(context);
        if (System.currentTimeMillis() - p.getLong(Prefs.TOLD_RAIN, 0) < RAIN_AGAIN) {
            return null;
        }
        try {
            final JSONObject json = new JSONObject(Weather.get(String.format(Locale.ROOT,
                    Weather.FORECAST + "&minutely_15=precipitation&forecast_minutely_15=4"
                            + "&timezone=auto", point[0], point[1])));
            final JSONArray rain = json.getJSONObject("minutely_15").getJSONArray("precipitation");
            // Each value is the rain of the quarter hour before its time, the first one ending
            // now: dry in that one, rain in one of the next three.
            if (rain.length() < 2 || rain.optDouble(0) >= 0.1) {
                return null;
            }
            for (int i = 1; i < rain.length(); i++) {
                if (rain.optDouble(i) >= 0.2) {
                    p.edit().putLong(Prefs.TOLD_RAIN, System.currentTimeMillis()).apply();
                    return context.getString(R.string.tell_rain, (i - 1) * 15 + 10);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "speaking up: rain " + e.getMessage());
        }
        return null;
    }

    // ---------------------------------------------------------------- what was said

    private static Set<String> told(Context context, String key) {
        return new HashSet<>(Prefs.get(context).getStringSet(key, new HashSet<>()));
    }

    /** What was said, kept small: the last 40 things are enough to say none twice. */
    private static void keep(Context context, String key, Set<String> told) {
        final List<String> all = new ArrayList<>(told);
        while (all.size() > 40) {
            all.remove(0);
        }
        Prefs.get(context).edit().putStringSet(key, new HashSet<>(all)).apply();
    }
}
