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

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Keeps a live connection to Home Assistant (its WebSocket API, as its own app does) while a
 * doorbell is there and the doorbell window is on, and opens {@link DoorbellActivity} when
 * one rings. Doorbells: event entities of the device class doorbell (Home Assistant 2023.8
 * on: Ring, Reolink, UniFi Protect, ...), and binary sensors named like one ("Klingel",
 * "doorbell", "ding"). The watch is told only about those (subscribe_entities, which an
 * ordinary user's token may use).
 */
public class HomeWatch extends Service {

    private static final String CHANNEL = "home_watch";
    private static final long RETRY_MAX = 5 * 60_000;
    /** No doorbell (or no access): looked for again after this long. */
    private static final long LOOK_AGAIN = 30 * 60_000;

    private volatile boolean mStopped;
    private volatile WebSocket mSocket;
    private Thread mThread;

    /** Starts or stops the watch as the settings are. */
    static void apply(Context context) {
        final Intent intent = new Intent(context, HomeWatch.class);
        if (HomeAssistant.configured(context) && Prefs.flag(context, Prefs.HA_DOORBELL, true)) {
            context.startForegroundService(intent);
        } else {
            context.stopService(intent);
        }
    }

    /** A doorbell: its entity id, its name, and the camera beside it ("" for none). */
    static final class Bell {
        final String id;
        final String name;
        final String camera;

        Bell(String id, String name, String camera) {
            this.id = id;
            this.name = name;
            this.camera = camera;
        }
    }

    /** The doorbells there are, each with the camera of its area or name if there is one. */
    static List<Bell> doorbells(Context context) throws IOException, JSONException {
        final JSONArray states = new JSONArray(HomeAssistant.request(context, "GET",
                "/api/states", null));
        final List<JSONObject> cameras = new ArrayList<>();
        final List<JSONObject> bells = new ArrayList<>();
        for (int i = 0; i < states.length(); i++) {
            final JSONObject s = states.getJSONObject(i);
            final String id = s.optString("entity_id");
            final JSONObject a = s.optJSONObject("attributes");
            final String cls = a == null ? "" : a.optString("device_class");
            final String name = a == null ? id : a.optString("friendly_name", id);
            if (id.startsWith("camera.")) {
                cameras.add(s);
            } else if (id.startsWith("event.") && "doorbell".equals(cls)) {
                bells.add(s);
            } else if (id.startsWith("binary_sensor.") && HomeIndex.plain(id + " " + name)
                    .matches(".*\\b(klingel\\w*|tuerklingel|doorbell|ding)\\b.*")) {
                bells.add(s);
            }
        }
        final List<Bell> out = new ArrayList<>();
        for (JSONObject b : bells) {
            final String id = b.optString("entity_id");
            final JSONObject a = b.optJSONObject("attributes");
            final String name = a == null ? id : a.optString("friendly_name", id);
            out.add(new Bell(id, name, camera(context, id, name, cameras)));
        }
        return out;
    }

    /** Words that say "doorbell", not where: they do not tie a camera to a bell. */
    private static final Set<String> BELL_WORDS = new HashSet<>(java.util.Arrays.asList(
            "klingel", "tuerklingel", "doorbell", "ding", "ring", "event", "camera", "kamera",
            "binary", "sensor", "pressed", "button", "taste", "the", "der", "die", "das"));

    /** The camera in the bell's area, else one sharing a word of its name ("Haustür"). */
    private static String camera(Context context, String bell, String name,
            List<JSONObject> cameras) {
        String area = "";
        try {
            final HomeIndex.Thing t = HomeIndex.get(context, bell);
            area = t == null ? "" : t.area;
        } catch (IOException | JSONException e) {
            // Without areas, by name alone.
        }
        String byName = "";
        final Set<String> words = new HashSet<>();
        for (String w : HomeIndex.plain(bell.replace('_', ' ') + " " + name).split(" ")) {
            if (w.length() > 2 && !BELL_WORDS.contains(w)) {
                words.add(w);
            }
        }
        for (JSONObject c : cameras) {
            final String id = c.optString("entity_id");
            final JSONObject a = c.optJSONObject("attributes");
            final String cName = a == null ? id : a.optString("friendly_name", id);
            if (!area.isEmpty()) {
                try {
                    final HomeIndex.Thing t = HomeIndex.get(context, id);
                    if (t != null && area.equals(t.area)) {
                        return id;
                    }
                } catch (IOException | JSONException e) {
                    // By name below.
                }
            }
            if (byName.isEmpty()) {
                for (String w : HomeIndex.plain(id.replace('_', ' ') + " " + cName).split(" ")) {
                    if (words.contains(w)) {
                        byName = id;
                        break;
                    }
                }
            }
        }
        return byName;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        final NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,
                getString(R.string.doorbell_channel), NotificationManager.IMPORTANCE_MIN));
        final PendingIntent settings = PendingIntent.getActivity(this, 1,
                new Intent(this, SettingsActivity.class), PendingIntent.FLAG_UPDATE_CURRENT);
        startForeground(8, new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_home)
                .setContentTitle(getString(R.string.doorbell_watching))
                .setContentIntent(settings)
                .setOngoing(true)
                .build());
        mThread = new Thread(this::run, "ONFireAI-homewatch");
        mThread.start();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        mStopped = true;
        final WebSocket s = mSocket;
        if (s != null) {
            s.close();
        }
        if (mThread != null) {
            mThread.interrupt();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void run() {
        long wait = 5000;
        while (!mStopped) {
            try {
                final List<Bell> bells = doorbells(this);
                if (bells.isEmpty()) {
                    Log.i(TAG, "home watch: no doorbell");
                    SystemClock.sleep(LOOK_AGAIN);
                    continue;
                }
                watch(bells);
                wait = 5000;
            } catch (SecurityException e) {
                Log.w(TAG, "home watch: " + e.getMessage());
                SystemClock.sleep(LOOK_AGAIN);
            } catch (Exception e) {
                if (mStopped) {
                    return;
                }
                Log.i(TAG, "home watch: " + e);
                SystemClock.sleep(wait);
                wait = Math.min(wait * 2, RETRY_MAX);
            }
        }
    }

    /** One connection: auth, subscribe to the bells, and wait for them until it ends. */
    private void watch(List<Bell> bells) throws IOException, JSONException {
        final String base = Net.base(Prefs.string(this, Prefs.HA_URL), "http");
        final String ws = base.replaceFirst("(?i)^http", "ws") + "/api/websocket";
        final Map<String, Bell> byId = new HashMap<>();
        final JSONArray ids = new JSONArray();
        for (Bell b : bells) {
            byId.put(b.id, b);
            ids.put(b.id);
        }
        try (WebSocket s = new WebSocket(ws, 30_000)) {
            mSocket = s;
            if (!"auth_required".equals(new JSONObject(s.receive()).optString("type"))) {
                throw new IOException("home watch: no auth asked");
            }
            s.send(new JSONObject().put("type", "auth")
                    .put("access_token", Prefs.string(this, Prefs.HA_TOKEN)).toString());
            final JSONObject auth = new JSONObject(s.receive());
            if (!"auth_ok".equals(auth.optString("type"))) {
                throw new SecurityException("home watch: " + auth.optString("message",
                        auth.optString("type")));
            }
            s.send(new JSONObject().put("id", 1).put("type", "subscribe_entities")
                    .put("entity_ids", ids).toString());
            Log.i(TAG, "home watch: " + bells.size() + " doorbell(s)");
            final Map<String, String> known = new HashMap<>();
            final Map<String, Long> rang = new HashMap<>();
            int id = 2;
            boolean pinged = false;
            final long started = SystemClock.elapsedRealtime();
            while (!mStopped) {
                // Once an hour anew: a doorbell added in Home Assistant is then seen too.
                if (SystemClock.elapsedRealtime() - started > 60 * 60_000) {
                    return;
                }
                final String text;
                try {
                    text = s.receive();
                } catch (IOException e) {
                    if (!WebSocket.timedOut(e) || pinged) {
                        throw e;
                    }
                    s.send(new JSONObject().put("id", id++).put("type", "ping").toString());
                    pinged = true;
                    continue;
                }
                pinged = false;
                final JSONObject m = new JSONObject(text);
                if (!"event".equals(m.optString("type"))) {
                    continue;
                }
                final JSONObject e = m.optJSONObject("event");
                if (e == null) {
                    continue;
                }
                final JSONObject added = e.optJSONObject("a");
                if (added != null) {
                    for (Iterator<String> it = added.keys(); it.hasNext(); ) {
                        final String k = it.next();
                        known.put(k, added.getJSONObject(k).optString("s"));
                    }
                }
                final JSONObject changed = e.optJSONObject("c");
                if (changed == null) {
                    continue;
                }
                for (Iterator<String> it = changed.keys(); it.hasNext(); ) {
                    final String k = it.next();
                    final JSONObject plus = changed.getJSONObject(k).optJSONObject("+");
                    if (plus == null || !plus.has("s")) {
                        continue;
                    }
                    final String state = plus.optString("s");
                    final String before = known.put(k, state);
                    if (!rings(k, before, state)) {
                        continue;
                    }
                    final long now = SystemClock.elapsedRealtime();
                    final Long last = rang.get(k);
                    if (last != null && now - last < 10_000) {
                        continue;
                    }
                    rang.put(k, now);
                    final Bell b = byId.get(k);
                    if (b != null) {
                        DoorbellActivity.show(this, b);
                    }
                }
            }
        } finally {
            mSocket = null;
        }
    }

    /** An event entity rings with each new time stamp; a binary sensor when it turns on. */
    static boolean rings(String id, String before, String state) {
        final String s = state == null ? "" : state.toLowerCase(Locale.ROOT);
        if (s.isEmpty() || "unknown".equals(s) || "unavailable".equals(s)) {
            return false;
        }
        if (id.startsWith("event.")) {
            return before != null && !"unavailable".equals(before) && !s.equals(before);
        }
        return "on".equals(s) && !"on".equals(before);
    }
}
