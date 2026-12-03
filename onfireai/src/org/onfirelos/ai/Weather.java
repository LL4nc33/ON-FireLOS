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
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.Locale;

/**
 * The weather from Open-Meteo, as the clock's weather has it: no key, no account. "Here" is
 * the city of the tablet's time zone unless the user names a place.
 */
final class Weather {

    /** Open-Meteo's forecast for a point; the variables wanted follow. */
    static final String FORECAST =
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f";

    private Weather() {
    }

    /** "Here": the place the user set, else the city of the tablet's time zone. */
    static String homePlace(Context context) {
        final String home = Prefs.string(context, Prefs.HOME_PLACE);
        return home.isEmpty() ? Tools.zoneCity() : home;
    }

    static Tools.Result forTool(Context context, String place, int days) {
        final String where = place == null || place.trim().isEmpty() ? homePlace(context)
                : place.trim();
        try {
            final double[] point = new double[2];
            final String name = locate(context, where, point);
            if (name == null) {
                return new Tools.Result("error: place not found: " + where, null);
            }
            final int n = Math.max(1, Math.min(7, days <= 0 ? 3 : days));
            // The card shows the week whatever the model asked for.
            final int fetch = 7;
            final JSONObject json = new JSONObject(get(String.format(Locale.ROOT,
                    FORECAST + "&current=temperature_2m,apparent_temperature,weather_code,"
                            + "wind_speed_10m,wind_gusts_10m,wind_direction_10m,"
                            + "relative_humidity_2m,is_day"
                            + "&hourly=temperature_2m,weather_code,precipitation_probability,"
                            + "is_day&forecast_hours=25"
                            + "&daily=weather_code,temperature_2m_max,temperature_2m_min,"
                            + "precipitation_probability_max,precipitation_sum,sunrise,sunset,"
                            + "wind_gusts_10m_max,uv_index_max"
                            + "&timezone=auto&forecast_days=%d", point[0], point[1], fetch)));
            final StringBuilder out = new StringBuilder(name).append(": ");
            final JSONObject now = json.optJSONObject("current");
            if (now != null) {
                out.append("now ").append(round(now.optDouble("temperature_2m"))).append("°C (feels ")
                        .append(round(now.optDouble("apparent_temperature"))).append("°C), ")
                        .append(describe(now.optInt("weather_code"))).append(", wind ")
                        .append(round(now.optDouble("wind_speed_10m"))).append(" km/h (gusts ")
                        .append(round(now.optDouble("wind_gusts_10m"))).append("), humidity ")
                        .append(now.optInt("relative_humidity_2m")).append("%.\n");
            }
            final JSONObject daily = json.optJSONObject("daily");
            if (daily != null) {
                final JSONArray dates = daily.optJSONArray("time");
                // Today and tomorrow at least: "morgen" may come with days = 1.
                for (int i = 0; dates != null && i < Math.min(Math.max(n, 2), dates.length()); i++) {
                    out.append(dates.optString(i)).append(i == 0 ? " (today)" : i == 1
                            ? " (tomorrow)" : "").append(": ")
                            .append(describe(daily.optJSONArray("weather_code").optInt(i)))
                            .append(", ")
                            .append(round(daily.optJSONArray("temperature_2m_min").optDouble(i)))
                            .append(" to ")
                            .append(round(daily.optJSONArray("temperature_2m_max").optDouble(i)))
                            .append("°C, rain ")
                            .append(daily.optJSONArray("precipitation_probability_max").optInt(i))
                            .append("% (")
                            .append(daily.optJSONArray("precipitation_sum").optDouble(i))
                            .append(" mm), gusts up to ")
                            .append(round(daily.optJSONArray("wind_gusts_10m_max").optDouble(i)))
                            .append(" km/h");
                    final String sunset = daily.optJSONArray("sunset").optString(i, "");
                    if (i == 0 && sunset.length() >= 16) {
                        out.append(", sunset ").append(sunset.substring(11, 16));
                    }
                    out.append('\n');
                }
            }
            // The weather services' own warnings, where there is one for the place.
            final String warnings = Warnings.at(point[0], point[1]);
            // What is worth saying beyond the temperatures is decided here, not by the model:
            // a small one reads out every number it gets ("Wind 4 km/h", "no warnings").
            final StringBuilder notable = new StringBuilder();
            if (now != null && now.optDouble("wind_gusts_10m") >= 50) {
                notable.append("- now: strong wind, gusts of ")
                        .append(round(now.optDouble("wind_gusts_10m"))).append(" km/h\n");
            }
            for (int i = 0; daily != null && i < 2; i++) {
                final String day = i == 0 ? "today" : "tomorrow";
                final JSONArray gusts = daily.optJSONArray("wind_gusts_10m_max");
                final JSONArray rain = daily.optJSONArray("precipitation_probability_max");
                if (gusts != null && gusts.optDouble(i) >= 50) {
                    notable.append("- ").append(day).append(": strong wind, gusts up to ")
                            .append(round(gusts.optDouble(i))).append(" km/h\n");
                }
                if (rain != null && rain.optInt(i) >= 40) {
                    notable.append("- ").append(day).append(": it will probably rain\n");
                }
            }
            if (!warnings.isEmpty()) {
                out.append("OFFICIAL WARNING (say it first):\n").append(warnings);
            }
            if (notable.length() > 0) {
                out.append("ALSO WORTH SAYING (plain weather, not a warning):\n").append(notable);
            }
            out.append(days < 4
                    ? "To say, in at most two short sentences, all numbers in digits: now"
                    + " (temperature and sky) and the day asked about with its high and low,"
                    + " plus what is listed above for that day. Nothing else: no wind, humidity or"
                    + " rain chance unless listed, and the word warning only for an OFFICIAL"
                    + " WARNING.\n"
                    : "To say: the days asked about, each with sky, high and low, in a few short"
                    + " sentences; a warning first if there is one.\n");
            final JSONObject card = card(name, now, daily, json.optJSONObject("hourly"));
            if (card != null && !warnings.isEmpty()) {
                // On the card too, in the user's words, as a coloured band.
                final JSONArray bands = new JSONArray();
                for (String[] w : Warnings.spoken(context, point[0], point[1])) {
                    final String[] key = w[0].split(":");
                    bands.put(new JSONObject().put("text", w[1]).put("level",
                            key.length > 2 && key[0].equals("at") ? Integer.parseInt(key[2]) : 2));
                }
                card.put("warnings", bands);
            }
            return new Tools.Result(out.toString(), context.getString(R.string.chip_weather, name),
                    card);
        } catch (Exception e) {
            return new Tools.Result("error: weather unavailable (" + e.getMessage() + ")", null);
        }
    }

    /**
     * The answer card: now large with its details, the next hours, then the week with its
     * symbols.
     */
    private static JSONObject card(String place, JSONObject now, JSONObject daily,
            JSONObject hourly) {
        try {
            final JSONObject card = new JSONObject().put("type", "weather").put("place", place);
            if (now != null) {
                card.put("now", round(now.optDouble("temperature_2m")))
                        .put("feels", round(now.optDouble("apparent_temperature")))
                        .put("code", now.optInt("weather_code"))
                        .put("day", now.optInt("is_day", 1) == 1)
                        .put("wind", round(now.optDouble("wind_speed_10m")))
                        .put("gusts", round(now.optDouble("wind_gusts_10m")))
                        .put("dir", now.optInt("wind_direction_10m", -1))
                        .put("humidity", now.optInt("relative_humidity_2m"));
            }
            if (daily != null) {
                final JSONArray uv = daily.optJSONArray("uv_index_max");
                final JSONArray rise = daily.optJSONArray("sunrise");
                final JSONArray set = daily.optJSONArray("sunset");
                final JSONArray mm = daily.optJSONArray("precipitation_sum");
                if (uv != null) {
                    card.put("uv", round(uv.optDouble(0)));
                }
                if (rise != null && set != null && rise.optString(0).length() >= 16
                        && set.optString(0).length() >= 16) {
                    card.put("sunrise", rise.optString(0).substring(11, 16))
                            .put("sunset", set.optString(0).substring(11, 16));
                }
                if (mm != null) {
                    card.put("mm", mm.optDouble(0));
                }
            }
            // The next hours from the current one on, every hour.
            final JSONArray times = hourly == null ? null : hourly.optJSONArray("time");
            if (times != null) {
                final JSONArray hours = new JSONArray();
                for (int i = 0; i < times.length() && hours.length() < 24; i++) {
                    final String t = times.optString(i);
                    if (t.length() < 13) {
                        continue;
                    }
                    hours.put(new JSONObject().put("hour", Integer.parseInt(t.substring(11, 13)))
                            .put("code", hourly.optJSONArray("weather_code").optInt(i))
                            .put("temp", round(hourly.optJSONArray("temperature_2m").optDouble(i)))
                            .put("rain", hourly.optJSONArray("precipitation_probability")
                                    .optInt(i))
                            .put("day", hourly.optJSONArray("is_day").optInt(i, 1) == 1));
                }
                card.put("hours", hours);
            }
            final JSONArray days = new JSONArray();
            final JSONArray dates = daily == null ? null : daily.optJSONArray("time");
            for (int i = 0; dates != null && i < Math.min(7, dates.length()); i++) {
                days.put(new JSONObject().put("date", dates.optString(i))
                        .put("code", daily.optJSONArray("weather_code").optInt(i))
                        .put("max", round(daily.optJSONArray("temperature_2m_max").optDouble(i)))
                        .put("min", round(daily.optJSONArray("temperature_2m_min").optDouble(i)))
                        .put("rain", daily.optJSONArray("precipitation_probability_max")
                                .optInt(i)));
            }
            return card.put("days", days);
        } catch (org.json.JSONException e) {
            return null;
        }
    }

    /** Today in a card of forTool's (its max, min and rain); null when it has no days. */
    static JSONObject today(JSONObject card) {
        final JSONArray days = card.optJSONArray("days");
        return days == null ? null : days.optJSONObject(0);
    }

    private static long round(double d) {
        return Math.round(d);
    }

    /** Coordinates of a place, remembered once found. Returns its name or null. */
    static String locate(Context context, String place, double[] point) throws Exception {
        final SharedPreferences cache = context.getSharedPreferences("geo", Context.MODE_PRIVATE);
        final String key = place.toLowerCase(Locale.ROOT);
        final String hit = cache.getString(key, null);
        if (hit != null) {
            final String[] parts = hit.split("\\|", 3);
            point[0] = Double.parseDouble(parts[0]);
            point[1] = Double.parseDouble(parts[1]);
            return parts[2];
        }
        final JSONObject json = new JSONObject(get(
                "https://geocoding-api.open-meteo.com/v1/search?count=1&format=json&language="
                        + Locale.getDefault().getLanguage() + "&name="
                        + URLEncoder.encode(place, "UTF-8")));
        final JSONArray results = json.optJSONArray("results");
        if (results == null || results.length() == 0) {
            return null;
        }
        final JSONObject r = results.getJSONObject(0);
        point[0] = r.getDouble("latitude");
        point[1] = r.getDouble("longitude");
        final String name = r.optString("name", place);
        cache.edit().putString(key, point[0] + "|" + point[1] + "|" + name).apply();
        return name;
    }

    static String get(String address) throws IOException {
        return Net.get(address, 6000, 10000, null);
    }

    /** WMO weather codes in words, for the model to put into its own. */
    static String describe(int code) {
        if (code == 0) return "clear";
        if (code <= 2) return "partly cloudy";
        if (code == 3) return "overcast";
        if (code <= 48) return "fog";
        if (code <= 57) return "drizzle";
        if (code <= 67) return "rain";
        if (code <= 77) return "snow";
        if (code <= 82) return "rain showers";
        if (code <= 86) return "snow showers";
        return "thunderstorm";
    }
}
