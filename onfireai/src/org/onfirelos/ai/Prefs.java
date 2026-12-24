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
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;

/**
 * The assistant's settings. Server addresses and keys live only here, in the app's private
 * storage on the tablet - never in the ROM.
 */
final class Prefs {

    /** The app's log tag (adb shell setprop log.tag.ONFireAI DEBUG shows the debug lines). */
    static final String TAG = "ONFireAI";

    static final String URL = "url";
    static final String API_KEY = "api_key";
    static final String MODEL = "model";
    static final String SPEAK = "speak";
    static final String FOLLOW_UP = "follow_up";
    /** Talking into an answer stops it and is heard, without the wake word. */
    static final String BARGE_IN = "barge_in";
    static final String SOUNDS = "sounds";
    /** About the user: what to call them, and where home is (for the weather, "here"). */
    static final String USER_NAME = "user_name";
    static final String HOME_PLACE = "home_place";
    /** Web pages the search reads first, and pages it leaves out (addresses, by commas). */
    static final String SITES_PREFER = "sites_prefer";
    static final String SITES_AVOID = "sites_avoid";
    /** Skills turned off, by name, separated by commas. */
    static final String SKILLS_OFF = "skills_off";
    /** Said by itself (see Proactive): an appointment soon, a weather warning, rain soon. */
    static final String TELL_EVENTS = "tell_events";
    static final String TELL_WARNINGS = "tell_warnings";
    static final String TELL_RAIN = "tell_rain";
    static final String LISTEN_NOW = "listen_now";
    static final String SEARCH_URL = "search_url";
    static final String LEARN = "learn";
    static final String KEEP_LOG = "keep_log";
    static final String ASSISTANT_SET = "assistant_set";
    /** "auto" (a Whisper server when one is set, else Android's), "google" or "server". */
    static final String STT_MODE = "stt_mode";
    static final String STT_URL = "stt_url";
    static final String STT_MODEL = "stt_model";
    static final String STT_KEY = "stt_key";
    static final String SCREEN = "screen";
    static final String NOTIFICATIONS = "notifications";
    static final String EMBED_URL = "embed_url";
    static final String WAKE = "wake";
    static final String WAKE_WORD = "wake_word";
    static final String WAKE_CHARGING_ONLY = "wake_charging_only";
    static final String WAKE_THRESHOLD = "wake_threshold";
    static final String EMBED_MODEL = "embed_model";
    /** Packages the screen agent never reads, separated by commas. */
    static final String SCREEN_BLOCKED = "screen_blocked";
    /** The voice from a server: "openai" (compatible) or "elevenlabs", and its details. */
    static final String TTS_PROVIDER = "tts_provider";
    static final String TTS_URL = "tts_url";
    static final String TTS_KEY = "tts_key";
    static final String TTS_VOICE = "tts_voice";
    static final String TTS_MODEL = "tts_model";
    /** Home Assistant: its address and a long-lived access token. */
    static final String HA_URL = "ha_url";
    static final String HA_TOKEN = "ha_token";
    /** The Home Assistant area this tablet is in: "Licht an" means the light there. */
    static final String HA_AREA = "ha_area";
    /** The doorbell window (on by default; only where a doorbell is). */
    static final String HA_DOORBELL = "ha_doorbell";
    /** The Home Assistant to-do list behind a list ("ha_list_einkauf"), "-" for none. */
    static final String HA_LIST = "ha_list_";
    /** A news feed of one's own instead of the broadcaster for the region. */
    static final String NEWS_URL = "news_url";
    /** The guided first start was offered once; after that only on request. */
    static final String SETUP_DONE = "setup_done";
    /** The speech model was deleted by hand: never loaded again on its own. */
    static final String ASR_DECLINED = "asr_declined";
    /** The speech model was asked for by hand and is not there yet: go on after a restart. */
    static final String ASR_REQUESTED = "asr_requested";
    /** The speech model's language, "de" or "en"; empty for the tablet's own. */
    static final String ASR_LANGUAGE = "asr_language";
    /** When the sleep timer stops what plays (epoch ms); absent when none is set. */
    static final String SLEEP_AT = "sleep_at";
    /** The music volume while the sleep timer fades it out, to restore after a restart. */
    static final String SLEEP_VOLUME = "sleep_volume";
    /** ON-FireAI's screen was made the one shown while charging (once; changeable after). */
    static final String AMBIENT_SET = "ambient_set";
    /** What Proactive said already: when it last told of rain, and the keys of the rest. */
    static final String TOLD_RAIN = "told_rain";
    static final String TOLD_EVENTS = "told_events";
    static final String TOLD_WARNINGS = "told_warnings";
    /** The MCP servers the user added, as a JSON array (see Mcp). */
    static final String MCP_SERVERS = "mcp_servers";

    private Prefs() {
    }

    static SharedPreferences get(Context context) {
        return context.getSharedPreferences("onfireai", Context.MODE_PRIVATE);
    }

    static String string(Context context, String key) {
        return get(context).getString(key, "").trim();
    }

    static boolean flag(Context context, String key) {
        // Every switch is on until the user turns it off.
        return get(context).getBoolean(key, true);
    }

    /** A switch that starts otherwise, or a fact remembered (off until it is so). */
    static boolean flag(Context context, String key, boolean fallback) {
        return get(context).getBoolean(key, fallback);
    }

    /** Talking into an answer: off until the user turns it on (it may hear its own voice). */
    static boolean bargeIn(Context context) {
        return get(context).getBoolean(BARGE_IN, false);
    }

    static void put(Context context, String key, String value) {
        get(context).edit().putString(key, value == null ? "" : value.trim()).apply();
    }

    static void put(Context context, String key, boolean value) {
        get(context).edit().putBoolean(key, value).apply();
    }

    /** A list kept as JSON; empty when there is none or it cannot be read. */
    static JSONArray jsonArray(Context context, String key) {
        try {
            return new JSONArray(get(context).getString(key, "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    static void put(Context context, String key, JSONArray value) {
        get(context).edit().putString(key, value.toString()).apply();
    }

    /** The voice server is ElevenLabs (else an OpenAI-compatible one). */
    static boolean elevenLabs(Context context) {
        return "elevenlabs".equals(get(context).getString(TTS_PROVIDER, ""));
    }

    /** Where speech is read: "auto", "tablet", "google" or "server" (see STT_MODE). */
    static String sttMode(Context context) {
        return get(context).getString(STT_MODE, "auto");
    }

    static boolean configured(Context context) {
        return !string(context, URL).isEmpty();
    }
}
