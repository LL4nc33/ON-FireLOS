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
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Official weather warnings for a place, from the national weather service: GeoSphere
 * Austria in Austria, the DWD (through Bright Sky) in Germany. No key, no account; anywhere
 * else, and when a service cannot be reached, there are none to tell.
 */
final class Warnings {

    private static final String TAG = "ONFireAI";
    private static final String[] AT_TYPES = {"", "storm", "rain", "snow", "black ice",
            "thunderstorm", "heat", "cold"};
    private static final String[] AT_LEVELS = {"", "yellow", "orange", "red"};

    private Warnings() {
    }

    /** One line per warning in force or coming, "" for none. */
    static String at(double lat, double lon) {
        try {
            if (lat > 46.3 && lat < 49.1 && lon > 9.5 && lon < 17.2) {
                // The box holds Munich and Passau too: GeoSphere answers 404 there.
                try {
                    final String at = austria(lat, lon);
                    if (at != null) {
                        return at;
                    }
                } catch (Exception e) {
                    Log.i(TAG, "weather warnings: not in Austria (" + e.getMessage() + ")");
                }
            }
            if (lat > 47.2 && lat < 55.1 && lon > 5.8 && lon < 15.1) {
                return germany(lat, lon);
            }
        } catch (Exception e) {
            Log.w(TAG, "weather warnings: " + e.getMessage());
        }
        return "";
    }

    /**
     * The warnings to say aloud by themselves, each as {key, sentence}: the key stays the
     * same while the warning does, so it is said once. Empty where there are none.
     */
    static List<String[]> spoken(Context context, double lat, double lon) {
        final List<String[]> out = new ArrayList<>();
        try {
            if (lat > 46.3 && lat < 49.1 && lon > 9.5 && lon < 17.2) {
                try {
                    final JSONObject json = new JSONObject(get(String.format(Locale.ROOT,
                            "https://warnungen.zamg.at/wsapp/api/getWarningsForCoords"
                                    + "?lon=%.4f&lat=%.4f&lang=de", lon, lat)));
                    final JSONObject props = json.optJSONObject("properties");
                    if (props != null && props.optJSONObject("location") != null) {
                        final JSONArray list = props.optJSONArray("warnings");
                        final String[] types = context.getResources()
                                .getStringArray(R.array.tell_warning_types);
                        final String[] levels = context.getResources()
                                .getStringArray(R.array.tell_warning_levels);
                        for (int i = 0; list != null && i < list.length(); i++) {
                            final JSONObject w0 = list.optJSONObject(i);
                            final JSONObject w = w0 == null ? null
                                    : w0.optJSONObject("properties") != null
                                    ? w0.optJSONObject("properties") : w0;
                            if (w == null) {
                                continue;
                            }
                            final int type = w.optInt("warntypid");
                            final int level = w.optInt("warnstufeid");
                            final String what = context.getString(R.string.tell_warning_at,
                                    level > 0 && level < levels.length ? levels[level] : "",
                                    type > 0 && type < types.length ? types[type]
                                            : types[0]).trim();
                            out.add(new String[] {"at:" + type + ":" + level + ":"
                                    + w.optString("begin"), sentence(context, what,
                                    w.optString("end"))});
                        }
                        return out;
                    }
                } catch (Exception e) {
                    Log.i(TAG, "spoken warnings: not in Austria (" + e.getMessage() + ")");
                }
            }
            if (lat > 47.2 && lat < 55.1 && lon > 5.8 && lon < 15.1) {
                final JSONObject json = new JSONObject(get(String.format(Locale.ROOT,
                        "https://api.brightsky.dev/alerts?lat=%.4f&lon=%.4f", lat, lon)));
                final JSONArray list = json.optJSONArray("alerts");
                final boolean german = "de".equals(Locale.getDefault().getLanguage());
                for (int i = 0; list != null && i < list.length(); i++) {
                    final JSONObject a = list.optJSONObject(i);
                    if (a == null) {
                        continue;
                    }
                    out.add(new String[] {"de:" + a.optString("alert_id", a.optString("id")),
                            sentence(context, calm(a.optString(german ? "headline_de"
                                    : "headline_en")), a.optString("expires"))});
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "spoken warnings: " + e.getMessage());
        }
        return out;
    }

    /** "Achtung, amtliche Wetterwarnung: … bis 18:00 Uhr." */
    private static String sentence(Context context, String what, String end) {
        final Date until = date(end);
        String to = "";
        if (until != null) {
            final Calendar now = Calendar.getInstance();
            final Calendar then = Calendar.getInstance();
            then.setTime(until);
            final boolean today = now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
                    && now.get(Calendar.YEAR) == then.get(Calendar.YEAR);
            to = context.getString(R.string.tell_warning_until, new SimpleDateFormat(
                    today ? "H:mm" : "EEEE H:mm", Locale.getDefault()).format(until));
        }
        return context.getString(R.string.tell_warning, what, to);
    }

    /**
     * The DWD writes "Amtliche WARNUNG vor STURMBÖEN": said quietly, word for word, and
     * without its "Amtliche", which the sentence around it says already.
     */
    private static String calm(String headline) {
        final StringBuilder out = new StringBuilder();
        for (String word : headline.trim().replaceFirst("(?i)^(amtliche|official)\\s+", "")
                .split("\\s+")) {
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(word.length() > 1 && word.equals(word.toUpperCase(Locale.ROOT))
                    && !word.equals(word.toLowerCase(Locale.ROOT))
                    ? word.charAt(0) + word.substring(1).toLowerCase(Locale.getDefault()) : word);
        }
        return out.toString();
    }

    /** GeoSphere Austria; null when the point is not in Austria after all. */
    private static String austria(double lat, double lon) throws Exception {
        final JSONObject json = new JSONObject(get(String.format(Locale.ROOT,
                "https://warnungen.zamg.at/wsapp/api/getWarningsForCoords?lon=%.4f&lat=%.4f"
                        + "&lang=%s", lon, lat, Locale.getDefault().getLanguage())));
        final JSONObject props = json.optJSONObject("properties");
        if (props == null || props.optJSONObject("location") == null) {
            return null;
        }
        final JSONArray list = props.optJSONArray("warnings");
        final StringBuilder out = new StringBuilder();
        for (int i = 0; list != null && i < list.length(); i++) {
            final JSONObject w0 = list.optJSONObject(i);
            final JSONObject w = w0 == null ? null
                    : w0.optJSONObject("properties") != null ? w0.optJSONObject("properties")
                    : w0;
            if (w == null) {
                continue;
            }
            final int type = w.optInt("warntypid");
            final int level = w.optInt("warnstufeid");
            out.append("- ").append(level > 0 && level < AT_LEVELS.length ? AT_LEVELS[level]
                    : "").append(" warning: ").append(type > 0 && type < AT_TYPES.length
                    ? AT_TYPES[type] : "weather").append(when(w.optString("begin"),
                    w.optString("end")));
            final String text = w.optString("text").trim();
            if (!text.isEmpty()) {
                out.append(": ").append(text.length() > 200 ? text.substring(0, 200) + "…"
                        : text);
            }
            out.append('\n');
        }
        return out.toString();
    }

    /** The DWD's warnings for the place's district, through api.brightsky.dev. */
    private static String germany(double lat, double lon) throws Exception {
        final JSONObject json = new JSONObject(get(String.format(Locale.ROOT,
                "https://api.brightsky.dev/alerts?lat=%.4f&lon=%.4f", lat, lon)));
        final JSONArray list = json.optJSONArray("alerts");
        final boolean german = "de".equals(Locale.getDefault().getLanguage());
        final StringBuilder out = new StringBuilder();
        for (int i = 0; list != null && i < list.length(); i++) {
            final JSONObject a = list.optJSONObject(i);
            if (a == null) {
                continue;
            }
            out.append("- ").append(a.optString("severity")).append(": ")
                    .append(a.optString(german ? "headline_de" : "headline_en"))
                    .append(when(a.optString("onset"), a.optString("expires"))).append('\n');
        }
        return out.toString();
    }

    /** " (from … to …)" in local time, when the times can be read. */
    private static String when(String begin, String end) {
        final String b = time(begin);
        final String e = time(end);
        return b.isEmpty() && e.isEmpty() ? "" : " (" + (b.isEmpty() ? "" : "from " + b)
                + (e.isEmpty() ? "" : (b.isEmpty() ? "" : " ") + "until " + e) + ")";
    }

    /** Seconds since 1970, or an ISO time, as "Tue 14:00"; "" when it is neither. */
    private static String time(String s) {
        final Date d = date(s);
        return d == null ? "" : new SimpleDateFormat("EEE HH:mm", Locale.ENGLISH).format(d);
    }

    /** Seconds or milliseconds since 1970, or an ISO time; null when it is none of them. */
    private static Date date(String s) {
        if (s == null || s.isEmpty()) {
            return null;
        }
        try {
            if (s.matches("\\d{9,11}")) {
                return new Date(Long.parseLong(s) * 1000);
            } else if (s.matches("\\d{12,14}")) {
                return new Date(Long.parseLong(s));
            }
            return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT).parse(s);
        } catch (Exception e) {
            return null;
        }
    }

    private static String get(String address) throws Exception {
        final HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(4000);
        c.setReadTimeout(5000);
        c.setRequestProperty("User-Agent", "ON-FireAI");
        try {
            if (c.getResponseCode() != 200) {
                throw new java.io.IOException("HTTP " + c.getResponseCode());
            }
            return LlmClient.readAll(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }
}
