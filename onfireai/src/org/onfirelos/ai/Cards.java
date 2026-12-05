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

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Chronometer;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.List;
import java.util.Locale;

/**
 * Answers that are more than words: the weather with its symbols and the days ahead, a timer
 * that counts down, reminders, appointments and alarms as a neat list, and what is playing
 * with its cover and buttons. A tool hands its card over as JSON; the sheet draws it here.
 */
final class Cards {

    private final Context mContext;

    private Cards(Context context) {
        mContext = context;
    }

    /** The card's view, or null when the JSON is not one. */
    static View build(Context context, String json) {
        try {
            final JSONObject card = new JSONObject(json);
            final Cards c = new Cards(context);
            switch (card.optString("type")) {
                case "weather": return c.weather(card);
                case "timers": return c.timers(card);
                case "alarms": return c.alarms(card);
                case "list": return c.list(card);
                case "checklist": return c.checklist(card);
                case "media": return c.media();
                case "videos": return c.videos(card);
                case "images": return c.images(card);
                case "calc": return c.calc(card);
                case "news": return c.news(card);
                case "sources": return c.sources(card);
                case "info": return c.info(card);
                case "level": return c.level(card);
                case "switch": return c.toggle(card);
                case "home": return c.home(card);
                default: return null;
            }
        } catch (JSONException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- pieces

    private int dp(float v) {
        return Page.dp(mContext, v);
    }

    private LinearLayout panel() {
        final LinearLayout p = new LinearLayout(mContext);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setBackgroundResource(R.drawable.card_tonal);
        p.setPadding(dp(20), dp(16), dp(20), dp(16));
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        p.setLayoutParams(lp);
        return p;
    }

    private TextView text(CharSequence s, float sp, int color) {
        return Page.text(mContext, s, sp, color);
    }

    private ImageView icon(int res, int size) {
        final ImageView i = new ImageView(mContext);
        i.setImageResource(res);
        i.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return i;
    }

    private LinearLayout row() {
        final LinearLayout r = new LinearLayout(mContext);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    // ---------------------------------------------------------------- weather

    /** WMO weather codes as a symbol; clear and partly clear have a night face. */
    static int symbol(int code, boolean day) {
        if (code <= 1) {
            return day ? R.drawable.ic_w_sun : R.drawable.ic_w_moon;
        }
        if (code == 2) {
            return day ? R.drawable.ic_w_partly : R.drawable.ic_w_partly_night;
        }
        if (code == 3) {
            return R.drawable.ic_w_cloud;
        }
        if (code == 45 || code == 48) {
            return R.drawable.ic_w_fog;
        }
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) {
            return R.drawable.ic_w_snow;
        }
        if (code >= 95) {
            return R.drawable.ic_w_storm;
        }
        return R.drawable.ic_w_rain;
    }

    /** WMO weather codes in the user's words: "Leicht bewölkt", "Regenschauer". */
    private String words(int code) {
        final String[] w = mContext.getResources().getStringArray(R.array.weather_words);
        final int i;
        if (code == 0) i = 0;
        else if (code == 1) i = 1;
        else if (code == 2) i = 2;
        else if (code == 3) i = 3;
        else if (code <= 48) i = 4;
        else if (code <= 57) i = 5;
        else if (code <= 67) i = 6;
        else if (code <= 77) i = 7;
        else if (code <= 82) i = 8;
        else if (code <= 86) i = 9;
        else i = 10;
        return w[i];
    }

    /** Where the wind comes from, as a compass point: 270° is "W". */
    private String compass(int degrees) {
        if (degrees < 0) {
            return "";
        }
        final String[] points = mContext.getResources().getStringArray(R.array.compass);
        return points[Math.round(degrees / 45f) % 8];
    }

    /** A small block of a detail: its name quiet above, the value below. */
    private View detail(String label, String value) {
        final LinearLayout col = new LinearLayout(mContext);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text(label, 12, R.color.on_background_quiet));
        final TextView v = text(value, 16, R.color.on_background);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        col.addView(v);
        return col;
    }

    private View weather(JSONObject card) throws JSONException {
        final LinearLayout p = panel();
        final LinearLayout top = row();
        top.addView(icon(symbol(card.optInt("code"), card.optBoolean("day", true)), 64));
        final LinearLayout now = new LinearLayout(mContext);
        now.setOrientation(LinearLayout.VERTICAL);
        final TextView temp = text(card.optLong("now") + "°", 48, R.color.on_background);
        temp.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        temp.setIncludeFontPadding(false);
        now.addView(temp);
        now.addView(text(words(card.optInt("code")), 16, R.color.on_background));
        now.addView(text(mContext.getString(R.string.card_feels, card.optLong("feels")) + " · "
                + card.optString("place"), 14, R.color.on_background_quiet));
        final LinearLayout.LayoutParams nowLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        nowLp.setMarginStart(dp(16));
        top.addView(now, nowLp);
        // Today's high and low at the right, as on a phone's weather app.
        final JSONArray week = card.optJSONArray("days");
        if (week != null && week.length() > 0) {
            final JSONObject today = week.getJSONObject(0);
            final TextView range = text("↑ " + today.optLong("max") + "°   ↓ "
                    + today.optLong("min") + "°", 16, R.color.on_background_quiet);
            top.addView(range);
        }
        p.addView(top);

        // Official warnings, as a band in their colour.
        final JSONArray warnings = card.optJSONArray("warnings");
        for (int i = 0; warnings != null && i < warnings.length(); i++) {
            final JSONObject w = warnings.getJSONObject(i);
            final int level = w.optInt("level", 2);
            final int color = level >= 3 ? 0xFFD84A3A : level == 2 ? 0xFFF0A64A : 0xFFE8C547;
            final TextView band = text(w.optString("text"), 15, R.color.on_background);
            final android.graphics.drawable.GradientDrawable bg =
                    new android.graphics.drawable.GradientDrawable();
            bg.setCornerRadius(dp(12));
            bg.setColor((color & 0x00FFFFFF) | 0x40000000);
            bg.setStroke(Math.max(1, dp(1)), color);
            band.setBackground(bg);
            band.setPadding(dp(14), dp(10), dp(14), dp(10));
            final LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bLp.topMargin = dp(14);
            p.addView(band, bLp);
        }

        // The details of now: wind, humidity, UV, sun.
        if (card.has("wind")) {
            final LinearLayout facts = row();
            facts.setWeightSum(4);
            String wind = card.optLong("wind") + " km/h";
            final String from = compass(card.optInt("dir", -1));
            if (!from.isEmpty()) {
                wind += " " + from;
            }
            facts.addView(detail(mContext.getString(R.string.card_wind), wind),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            facts.addView(detail(mContext.getString(R.string.card_humidity),
                    card.optInt("humidity") + " %"),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (card.has("uv")) {
                facts.addView(detail(mContext.getString(R.string.card_uv),
                        String.valueOf(card.optLong("uv"))),
                        new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            }
            if (card.has("sunrise")) {
                facts.addView(detail(mContext.getString(R.string.card_sun),
                        "↑" + card.optString("sunrise") + "  ↓" + card.optString("sunset")),
                        new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            }
            final LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            fLp.topMargin = dp(16);
            p.addView(facts, fLp);
        }

        // The next hours, to swipe through.
        final JSONArray hours = card.optJSONArray("hours");
        if (hours != null && hours.length() > 1) {
            p.addView(divider());
            final android.widget.HorizontalScrollView scroll =
                    new android.widget.HorizontalScrollView(mContext);
            scroll.setHorizontalScrollBarEnabled(false);
            final LinearLayout strip = row();
            strip.setGravity(Gravity.TOP);
            // A line for the rain chance only when some hour has one worth showing.
            boolean any = false;
            for (int i = 0; i < hours.length(); i++) {
                any |= hours.getJSONObject(i).optInt("rain") >= 20;
            }
            final boolean wet = any;
            for (int i = 0; i < hours.length(); i++) {
                final JSONObject h = hours.getJSONObject(i);
                final LinearLayout col = new LinearLayout(mContext);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setGravity(Gravity.CENTER_HORIZONTAL);
                final TextView when = text(i == 0 ? mContext.getString(R.string.card_now)
                        : h.optInt("hour") + "", 13, R.color.on_background_quiet);
                col.addView(when);
                final ImageView sym = icon(symbol(h.optInt("code"), h.optBoolean("day", true)),
                        26);
                ((LinearLayout.LayoutParams) sym.getLayoutParams()).topMargin = dp(6);
                col.addView(sym);
                final TextView t = text(h.optLong("temp") + "°", 15, R.color.on_background);
                t.setPadding(0, dp(6), 0, 0);
                col.addView(t);
                final int rain = h.optInt("rain");
                if (wet) {
                    col.addView(text(rain >= 20 ? rain + "%" : " ", 12, R.color.weather_rain));
                }
                strip.addView(col, new LinearLayout.LayoutParams(dp(52),
                        ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            scroll.addView(strip);
            p.addView(scroll);
        }

        final JSONArray days = card.optJSONArray("days");
        if (days != null && days.length() > 1) {
            final LinearLayout strip = row();
            // Columns of different height (a rain line or not) start at the same top.
            strip.setGravity(Gravity.TOP);
            strip.setWeightSum(days.length());
            final SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
            final SimpleDateFormat out = new SimpleDateFormat("EEE", Locale.getDefault());
            for (int i = 0; i < days.length(); i++) {
                final JSONObject d = days.getJSONObject(i);
                final LinearLayout col = new LinearLayout(mContext);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setGravity(Gravity.CENTER_HORIZONTAL);
                String name;
                try {
                    name = i == 0 ? mContext.getString(R.string.card_today)
                            : out.format(in.parse(d.optString("date"))).replace(".", "");
                } catch (java.text.ParseException e) {
                    name = d.optString("date");
                }
                final TextView day = text(name, 13, R.color.on_background_quiet);
                day.setGravity(Gravity.CENTER_HORIZONTAL);
                col.addView(day);
                final ImageView sym = icon(symbol(d.optInt("code"), true), 28);
                ((LinearLayout.LayoutParams) sym.getLayoutParams()).topMargin = dp(6);
                col.addView(sym);
                final TextView range = text(d.optLong("max") + "° " , 14, R.color.on_background);
                range.append(colored(d.optLong("min") + "°"));
                final LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rLp.topMargin = dp(6);
                col.addView(range, rLp);
                if (d.optInt("rain") >= 30) {
                    final TextView rain = text(d.optInt("rain") + "%", 12, R.color.weather_rain);
                    rain.setGravity(Gravity.CENTER_HORIZONTAL);
                    col.addView(rain);
                }
                strip.addView(col, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            }
            p.addView(divider());
            p.addView(strip, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return p;
    }

    /** A thin line between the parts of a card. */
    private View divider() {
        final View line = new View(mContext);
        line.setBackgroundColor(mContext.getColor(R.color.divider));
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        lp.topMargin = dp(14);
        lp.bottomMargin = dp(14);
        line.setLayoutParams(lp);
        return line;
    }

    /** The low of a day, quieter than the high. */
    private CharSequence colored(String s) {
        final android.text.SpannableString span = new android.text.SpannableString(s);
        span.setSpan(new android.text.style.ForegroundColorSpan(
                mContext.getColor(R.color.on_background_quiet)), 0, s.length(), 0);
        return span;
    }

    // ---------------------------------------------------------------- timers

    private View timers(JSONObject card) throws JSONException {
        final JSONArray list = card.optJSONArray("timers");
        if (list == null || list.length() == 0) {
            return null;
        }
        final LinearLayout p = panel();
        for (int i = 0; i < list.length(); i++) {
            final JSONObject t = list.getJSONObject(i);
            final LinearLayout r = row();
            r.addView(icon(R.drawable.ic_timer, 24));
            final LinearLayout col = new LinearLayout(mContext);
            col.setOrientation(LinearLayout.VERTICAL);
            final String label = t.optString("label");
            col.addView(text(label.isEmpty() ? mContext.getString(R.string.card_timer) : label,
                    14, R.color.on_background_quiet));
            final String state = t.optString("state");
            final long end = t.optLong("end");
            if ("running".equals(state) && end > 0) {
                // It goes on counting down while the sheet is open.
                final Chronometer clock = new Chronometer(mContext);
                clock.setCountDown(true);
                clock.setBase(SystemClock.elapsedRealtime() + Math.max(0,
                        end - System.currentTimeMillis()));
                clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 32);
                clock.setTextColor(mContext.getColor(R.color.on_background));
                clock.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
                clock.setOnChronometerTickListener(c -> {
                    if (c.getBase() <= SystemClock.elapsedRealtime()) {
                        c.stop();
                        c.setText(R.string.card_timer_done);
                    }
                });
                clock.start();
                col.addView(clock);
            } else {
                final TextView still = text("expired".equals(state)
                        ? mContext.getString(R.string.card_timer_done)
                        : Clock.mmss(t.optLong("remaining")), 32, R.color.on_background);
                still.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
                col.addView(still);
                if ("paused".equals(state)) {
                    col.addView(text(mContext.getString(R.string.card_timer_paused), 13,
                            R.color.accent));
                }
            }
            final LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            colLp.setMarginStart(dp(16));
            r.addView(col, colLp);
            if (i > 0) {
                ((LinearLayout.LayoutParams) generate(r)).topMargin = dp(12);
            }
            p.addView(r);
        }
        return p;
    }

    private static ViewGroup.LayoutParams generate(View v) {
        if (v.getLayoutParams() == null) {
            v.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return v.getLayoutParams();
    }

    // ---------------------------------------------------------------- alarms

    private View alarms(JSONObject card) throws JSONException {
        final JSONArray list = card.optJSONArray("alarms");
        if (list == null || list.length() == 0) {
            return null;
        }
        final LinearLayout p = panel();
        final String[] names = new java.text.DateFormatSymbols(Locale.getDefault())
                .getShortWeekdays();
        for (int i = 0; i < list.length(); i++) {
            final JSONObject a = list.getJSONObject(i);
            final boolean on = a.optBoolean("on");
            final LinearLayout r = row();
            final TextView time = text(String.format(Locale.ROOT, "%d:%02d", a.optInt("hour"),
                    a.optInt("minute")), 28, on ? R.color.on_background
                    : R.color.on_background_quiet);
            time.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            r.addView(time, new LinearLayout.LayoutParams(dp(96),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            final StringBuilder days = new StringBuilder();
            final JSONArray d = a.optJSONArray("days");
            // The week from Monday, Sunday last, as it is written here.
            final java.util.List<Integer> order = new java.util.ArrayList<>();
            for (int k = 0; d != null && k < d.length(); k++) {
                order.add(d.optInt(k));
            }
            order.sort((x, y) -> Integer.compare((x + 5) % 7, (y + 5) % 7));
            for (int k = 0; k < order.size(); k++) {
                days.append(k > 0 ? " " : "").append(names[order.get(k)].replace(".", ""));
            }
            final String label = a.optString("label");
            final TextView what = text((days.length() == 0
                    ? mContext.getString(R.string.card_alarm_once) : days)
                    + (label.isEmpty() ? "" : " · " + label), 14, R.color.on_background_quiet);
            r.addView(what, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            r.addView(text(mContext.getString(on ? R.string.card_on : R.string.card_off), 14,
                    on ? R.color.accent : R.color.on_background_quiet));
            generate(r);
            if (i > 0) {
                ((LinearLayout.LayoutParams) r.getLayoutParams()).topMargin = dp(8);
            }
            p.addView(r);
        }
        return p;
    }

    // ---------------------------------------------------------------- calculations

    /** The calculation small, its result large; a tap shows it in the calculator app. */
    private View calc(JSONObject card) {
        final String result = card.optString("result");
        if (result.isEmpty()) {
            return null;
        }
        final LinearLayout p = panel();
        p.addView(text(card.optString("shown"), 16, R.color.on_background_quiet));
        final TextView big = text("= " + result, 34, R.color.on_background);
        big.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        big.setTextIsSelectable(true);
        p.addView(big);
        final String expression = card.optString("expression");
        p.setOnClickListener(v -> Calc.show(mContext, expression));
        return p;
    }

    // ---------------------------------------------------------------- reminders, appointments

    private View list(JSONObject card) throws JSONException {
        final JSONArray rows = card.optJSONArray("rows");
        if (rows == null || rows.length() == 0) {
            return null;
        }
        final LinearLayout p = panel();
        final int glyph = "event".equals(card.optString("icon")) ? R.drawable.ic_event
                : R.drawable.ic_bell;
        for (int i = 0; i < rows.length(); i++) {
            final JSONObject e = rows.getJSONObject(i);
            final LinearLayout r = row();
            r.setGravity(Gravity.TOP);
            final ImageView g = icon(glyph, 20);
            ((LinearLayout.LayoutParams) g.getLayoutParams()).topMargin = dp(2);
            r.addView(g);
            final LinearLayout col = new LinearLayout(mContext);
            col.setOrientation(LinearLayout.VERTICAL);
            final TextView when = text(e.optString("time"), 14, R.color.accent);
            when.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            col.addView(when);
            col.addView(text(e.optString("text"), 17, R.color.on_background));
            final LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            colLp.setMarginStart(dp(14));
            r.addView(col, colLp);
            generate(r);
            if (i > 0) {
                ((LinearLayout.LayoutParams) r.getLayoutParams()).topMargin = dp(12);
            }
            p.addView(r);
        }
        return p;
    }

    // ---------------------------------------------------------------- videos

    /**
     * Videos side by side to swipe through: the picture with its length, the title, the
     * channel and views. A tap plays it in the browser, with sound.
     */
    private View videos(JSONObject card) throws JSONException {
        final JSONArray videos = card.optJSONArray("videos");
        if (videos == null || videos.length() == 0) {
            return null;
        }
        final android.widget.HorizontalScrollView scroll =
                new android.widget.HorizontalScrollView(mContext);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        final LinearLayout strip = new LinearLayout(mContext);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        final int width = dp(236);
        for (int i = 0; i < videos.length(); i++) {
            final JSONObject v = videos.getJSONObject(i);
            final LinearLayout tile = new LinearLayout(mContext);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setBackgroundResource(R.drawable.card_tonal);
            tile.setClipToOutline(true);
            final android.widget.FrameLayout picture = new android.widget.FrameLayout(mContext);
            final ImageView thumb = new ImageView(mContext);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setBackgroundColor(0xFF20241E);
            picture.addView(thumb, new android.widget.FrameLayout.LayoutParams(width,
                    width * 9 / 16));
            final String length = v.optString("length");
            if (!length.isEmpty()) {
                final TextView badge = text(length, 12, android.R.color.white);
                badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                badge.setBackgroundColor(0xCC000000);
                badge.setPadding(dp(6), dp(2), dp(6), dp(2));
                final android.widget.FrameLayout.LayoutParams blp =
                        new android.widget.FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                Gravity.BOTTOM | Gravity.END);
                blp.setMargins(0, 0, dp(8), dp(8));
                picture.addView(badge, blp);
            }
            tile.addView(picture);
            final TextView title = text(v.optString("title"), 15, R.color.on_background);
            title.setMaxLines(2);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            title.setPadding(dp(12), dp(10), dp(12), 0);
            tile.addView(title, new LinearLayout.LayoutParams(width,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            final String views = v.optString("views");
            final TextView meta = text(v.optString("channel") + (views.isEmpty() ? ""
                    : " · " + views), 13, R.color.on_background_quiet);
            meta.setSingleLine(true);
            meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
            meta.setPadding(dp(12), dp(4), dp(12), dp(12));
            tile.addView(meta, new LinearLayout.LayoutParams(width,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            final String url = v.optString("url");
            tile.setOnClickListener(x -> Tools.openVideo(mContext, url));
            tile.setForeground(mContext.getDrawable(android.R.drawable.list_selector_background));
            final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                lp.setMarginStart(dp(12));
            }
            strip.addView(tile, lp);
            loadPicture(thumb, "https://i.ytimg.com/vi/" + v.optString("id")
                    + "/mqdefault.jpg");
        }
        scroll.addView(strip);
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        scroll.setLayoutParams(lp);
        return scroll;
    }

    /** Pictures side by side to swipe through; a tap shows one large with its source. */
    private View images(JSONObject card) throws JSONException {
        final JSONArray images = card.optJSONArray("images");
        if (images == null || images.length() == 0) {
            return null;
        }
        final android.widget.HorizontalScrollView scroll =
                new android.widget.HorizontalScrollView(mContext);
        scroll.setHorizontalScrollBarEnabled(false);
        final LinearLayout strip = new LinearLayout(mContext);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        final int height = dp(180);
        for (int i = 0; i < images.length(); i++) {
            final JSONObject im = images.getJSONObject(i);
            final ImageView picture = new ImageView(mContext);
            picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
            picture.setBackgroundResource(R.drawable.card_tonal);
            picture.setClipToOutline(true);
            picture.setContentDescription(im.optString("title"));
            final String full = im.optString("full");
            final String title = im.optString("title");
            final String source = im.optString("source");
            picture.setOnClickListener(x -> showLarge(full, title, source));
            final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(220), height);
            if (i > 0) {
                lp.setMarginStart(dp(10));
            }
            strip.addView(picture, lp);
            loadPicture(picture, im.optString("thumb"));
        }
        scroll.addView(strip);
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        scroll.setLayoutParams(lp);
        return scroll;
    }

    private void showLarge(String url, String title, String source) {
        final ImageView view = new ImageView(mContext);
        view.setAdjustViewBounds(true);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setMinimumHeight(dp(240));
        loadPicture(view, url);
        new android.app.AlertDialog.Builder(mContext)
                .setTitle(title)
                .setMessage(source)
                .setView(view)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    /** A picture from the web, in the background; kept for the next look. */
    private static final android.util.LruCache<String, Bitmap> PICTURES =
            new android.util.LruCache<>(24);

    private void loadPicture(ImageView view, String address) {
        final Bitmap known = PICTURES.get(address);
        if (known != null) {
            view.setImageBitmap(known);
            return;
        }
        view.setTag(address);
        new Thread(() -> {
            try {
                // Wikimedia turns away pictures fetched without a name.
                final java.net.HttpURLConnection c = Net.open(address, 5000, 8000, Images.AGENT);
                final Bitmap b;
                try (java.io.InputStream in = c.getInputStream()) {
                    // Read whole (at most 10 MB), then decoded no larger than needed: a
                    // photo from the web can be 4000 pixels wide, too much for this memory.
                    final byte[] data = Net.readBytes(in, 10_000_000);
                    final android.graphics.BitmapFactory.Options o =
                            new android.graphics.BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, o);
                    int sample = 1;
                    while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= 1200) {
                        sample *= 2;
                    }
                    o.inJustDecodeBounds = false;
                    o.inSampleSize = sample;
                    b = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, o);
                } finally {
                    c.disconnect();
                }
                if (b == null) {
                    android.util.Log.w(TAG, "picture: not an image, HTTP "
                            + c.getResponseCode());
                }
                if (b != null) {
                    PICTURES.put(address, b);
                    view.post(() -> {
                        if (address.equals(view.getTag())) {
                            view.setImageBitmap(b);
                        }
                    });
                }
            } catch (Exception e) {
                // No picture: the tile keeps its dark ground and still plays.
                android.util.Log.w(TAG, "picture: " + e);
            }
        }, "ONFireAI-picture").start();
    }

    // ---------------------------------------------------------------- lists

    /** A list with its title; open items with a ring, done ones ticked, struck and quiet. */
    private View checklist(JSONObject card) throws JSONException {
        final LinearLayout p = panel();
        final TextView title = text(card.optString("title"), 14, R.color.accent);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        p.addView(title);
        final JSONArray rows = card.optJSONArray("rows");
        if (rows == null || rows.length() == 0) {
            p.addView(text(mContext.getString(R.string.card_list_empty), 17,
                    R.color.on_background_quiet));
            return p;
        }
        for (int i = 0; i < rows.length() && i < 30; i++) {
            final JSONObject e = rows.getJSONObject(i);
            final boolean done = e.optBoolean("done");
            final LinearLayout r = row();
            r.addView(icon(done ? R.drawable.ic_check : R.drawable.ic_ring, 20));
            final TextView t = text(e.optString("text"), 17, done ? R.color.on_background_quiet
                    : R.color.on_background);
            if (done) {
                t.setPaintFlags(t.getPaintFlags() | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
            }
            final LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            tLp.setMarginStart(dp(14));
            r.addView(t, tLp);
            generate(r);
            ((LinearLayout.LayoutParams) r.getLayoutParams()).topMargin = dp(10);
            p.addView(r);
        }
        return p;
    }

    // ---------------------------------------------------------------- what is playing

    /** Drawn from the player itself, so it is current whenever the sheet is rebuilt. */
    private View media() {
        final MediaController c = Tools.activeController(mContext);
        if (c == null || c.getMetadata() == null) {
            return null;
        }
        final MediaMetadata m = c.getMetadata();
        final LinearLayout p = panel();
        final LinearLayout r = row();
        final ImageView art = new ImageView(mContext);
        Bitmap cover = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (cover == null) {
            cover = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        }
        if (cover != null) {
            art.setImageBitmap(cover);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        } else {
            art.setImageResource(R.drawable.ic_music);
            art.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            art.setBackgroundResource(R.drawable.round_button);
        }
        art.setClipToOutline(true);
        art.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(12));
            }
        });
        r.addView(art, new LinearLayout.LayoutParams(dp(64), dp(64)));
        final LinearLayout col = new LinearLayout(mContext);
        col.setOrientation(LinearLayout.VERTICAL);
        final TextView title = text(Tools.nonNull(m.getString(MediaMetadata.METADATA_KEY_TITLE)),
                17, R.color.on_background);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(title);
        final TextView artist = text(Tools.nonNull(m.getString(MediaMetadata.METADATA_KEY_ARTIST)),
                14, R.color.on_background_quiet);
        artist.setMaxLines(1);
        artist.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(artist);
        final LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        colLp.setMarginStart(dp(14));
        r.addView(col, colLp);
        final MediaController.TransportControls t = c.getTransportControls();
        // Skipping only where the player can (a radio station cannot).
        final long actions = c.getPlaybackState() == null ? 0
                : c.getPlaybackState().getActions();
        if ((actions & PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0) {
            r.addView(button(R.drawable.ic_previous, v -> t.skipToPrevious()));
        }
        final boolean playing = c.getPlaybackState() != null
                && (c.getPlaybackState().getState() == PlaybackState.STATE_PLAYING
                || c.getPlaybackState().getState() == PlaybackState.STATE_BUFFERING);
        final ImageButton play = button(playing ? R.drawable.ic_pause : R.drawable.ic_play, null);
        play.setOnClickListener(v -> {
            final PlaybackState s = c.getPlaybackState();
            final boolean now = s != null && s.getState() == PlaybackState.STATE_PLAYING;
            if (now) {
                t.pause();
            } else {
                t.play();
            }
            play.setImageResource(now ? R.drawable.ic_play : R.drawable.ic_pause);
        });
        r.addView(play);
        if ((actions & PlaybackState.ACTION_SKIP_TO_NEXT) != 0) {
            r.addView(button(R.drawable.ic_next, v -> t.skipToNext()));
        }
        p.addView(r);
        return p;
    }

    private ImageButton button(int res, View.OnClickListener click) {
        final ImageButton b = new ImageButton(mContext);
        b.setImageResource(res);
        b.setBackgroundResource(R.drawable.round_button);
        b.setOnClickListener(click);
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(44), dp(44));
        lp.setMarginStart(dp(8));
        b.setLayoutParams(lp);
        return b;
    }

    // ---------------------------------------------------------------- news

    /** A page in the browser, as a tap on a headline or a source opens it. */
    private void open(String url) {
        if (url == null || url.isEmpty()) {
            return;
        }
        try {
            mContext.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse(url))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            android.util.Log.w(TAG, "open: " + e);
        }
    }

    /** "vor 12 Min.", "vor 3 Std.", "Gestern", else the date. */
    private String ago(long at) {
        if (at <= 0) {
            return "";
        }
        final long min = (System.currentTimeMillis() - at) / 60000;
        if (min < 1) {
            return mContext.getString(R.string.card_minutes_ago, 1);
        }
        if (min < 60) {
            return mContext.getString(R.string.card_minutes_ago, (int) min);
        }
        if (min < 24 * 60) {
            return mContext.getString(R.string.card_hours_ago, (int) (min / 60));
        }
        if (min < 48 * 60) {
            return mContext.getString(R.string.card_yesterday);
        }
        return android.text.format.DateFormat.getMediumDateFormat(mContext)
                .format(new java.util.Date(at));
    }

    /** A picture with rounded corners, filled from the web. */
    private ImageView picture(String url, int w, int h) {
        final ImageView v = new ImageView(mContext);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setBackgroundColor(mContext.getColor(R.color.divider));
        v.setClipToOutline(true);
        v.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(12));
            }
        });
        v.setLayoutParams(new LinearLayout.LayoutParams(w, h));
        loadPicture(v, url);
        return v;
    }

    /** The headlines of the feed: each with its age and, where the feed has one, a picture. */
    private View news(JSONObject card) throws JSONException {
        final JSONArray items = card.optJSONArray("items");
        if (items == null || items.length() == 0) {
            return null;
        }
        final LinearLayout p = panel();
        final TextView source = text(card.optString("source"), 14, R.color.accent);
        source.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        p.addView(source);
        for (int i = 0; i < items.length(); i++) {
            final JSONObject it = items.getJSONObject(i);
            if (i > 0) {
                p.addView(divider());
            }
            final LinearLayout r = row();
            final LinearLayout col = new LinearLayout(mContext);
            col.setOrientation(LinearLayout.VERTICAL);
            final TextView title = text(it.optString("title"), 17, R.color.on_background);
            title.setMaxLines(3);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(title);
            final String when = ago(it.optLong("at"));
            if (!when.isEmpty()) {
                final TextView w = text(when, 13, R.color.on_background_quiet);
                w.setPadding(0, dp(4), 0, 0);
                col.addView(w);
            }
            r.addView(col, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            final String image = it.optString("image");
            if (!image.isEmpty()) {
                final ImageView pic = picture(image, dp(112), dp(72));
                ((LinearLayout.LayoutParams) pic.getLayoutParams()).setMarginStart(dp(16));
                r.addView(pic);
            }
            final String url = it.optString("url");
            if (!url.isEmpty()) {
                r.setOnClickListener(v -> open(url));
                r.setBackgroundResource(android.R.drawable.list_selector_background);
            }
            if (i == 0) {
                final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(12);
                r.setLayoutParams(lp);
            }
            p.addView(r);
        }
        return p;
    }

    // ---------------------------------------------------------------- sources

    /** Where a web answer comes from: the pages side by side, each opens on a tap. */
    private View sources(JSONObject card) throws JSONException {
        final JSONArray list = card.optJSONArray("sources");
        if (list == null || list.length() == 0) {
            return null;
        }
        final LinearLayout outer = new LinearLayout(mContext);
        outer.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout.LayoutParams oLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        oLp.topMargin = dp(10);
        outer.setLayoutParams(oLp);
        final TextView head = text(mContext.getString(R.string.card_sources), 13,
                R.color.on_background_quiet);
        head.setPadding(dp(4), 0, 0, dp(6));
        outer.addView(head);
        final android.widget.HorizontalScrollView scroll =
                new android.widget.HorizontalScrollView(mContext);
        scroll.setHorizontalScrollBarEnabled(false);
        final LinearLayout strip = new LinearLayout(mContext);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        final int width = dp(200);
        for (int i = 0; i < list.length(); i++) {
            final JSONObject s = list.getJSONObject(i);
            final LinearLayout tile = new LinearLayout(mContext);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setBackgroundResource(R.drawable.card_tonal);
            tile.setClipToOutline(true);
            final String image = s.optString("image");
            if (!image.isEmpty()) {
                final ImageView pic = new ImageView(mContext);
                pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
                pic.setBackgroundColor(mContext.getColor(R.color.divider));
                tile.addView(pic, new LinearLayout.LayoutParams(width, dp(100)));
                loadPicture(pic, image);
            }
            final TextView name = text(s.optString("name"), 13, R.color.accent);
            name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setPadding(dp(12), dp(10), dp(12), 0);
            tile.addView(name, new LinearLayout.LayoutParams(width,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            final TextView title = text(s.optString("title"), 14, R.color.on_background);
            title.setMaxLines(image.isEmpty() ? 4 : 2);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            title.setPadding(dp(12), dp(4), dp(12), dp(12));
            tile.addView(title, new LinearLayout.LayoutParams(width,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            final String url = s.optString("url");
            tile.setOnClickListener(x -> open(url));
            tile.setForeground(mContext.getDrawable(android.R.drawable.list_selector_background));
            final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width,
                    ViewGroup.LayoutParams.MATCH_PARENT);
            if (i > 0) {
                lp.setMarginStart(dp(10));
            }
            strip.addView(tile, lp);
        }
        scroll.addView(strip);
        outer.addView(scroll);
        return outer;
    }

    // ---------------------------------------------------------------- explained things

    /**
     * A recipe, a person, a place, a thing explained: a picture, the key facts as small
     * blocks, lists (ingredients) and numbered steps. The model fills it; the picture is
     * looked up by the tool.
     */
    private View info(JSONObject card) throws JSONException {
        final LinearLayout p = panel();
        final String image = card.optString("image");
        if (!image.isEmpty()) {
            final ImageView pic = picture(image, ViewGroup.LayoutParams.MATCH_PARENT, dp(220));
            ((LinearLayout.LayoutParams) pic.getLayoutParams()).bottomMargin = dp(14);
            final String full = card.optString("image_full", image);
            final String title = card.optString("title");
            pic.setOnClickListener(x -> showLarge(full, title, card.optString("image_source")));
            p.addView(pic);
        }
        final TextView title = text(card.optString("title"), 24, R.color.on_background);
        title.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        p.addView(title);
        final String sub = card.optString("subtitle");
        if (!sub.isEmpty()) {
            final TextView s = text(sub, 15, R.color.on_background_quiet);
            s.setPadding(0, dp(2), 0, 0);
            p.addView(s);
        }
        final JSONArray facts = card.optJSONArray("facts");
        if (facts != null && facts.length() > 0) {
            // Four blocks to a row.
            LinearLayout r = null;
            for (int i = 0; i < facts.length() && i < 8; i++) {
                if (i % 4 == 0) {
                    r = row();
                    r.setGravity(Gravity.TOP);
                    r.setWeightSum(4);
                    final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.topMargin = dp(i == 0 ? 16 : 10);
                    p.addView(r, lp);
                }
                final JSONObject f = facts.getJSONObject(i);
                r.addView(detail(f.optString("label"), f.optString("value")),
                        new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            }
        }
        final JSONArray sections = card.optJSONArray("sections");
        for (int i = 0; sections != null && i < sections.length(); i++) {
            final JSONObject s = sections.getJSONObject(i);
            final JSONArray items = s.optJSONArray("items");
            if (items == null || items.length() == 0) {
                continue;
            }
            p.addView(divider());
            final TextView head = text(s.optString("title"), 14, R.color.accent);
            head.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            p.addView(head);
            for (int k = 0; k < items.length() && k < 30; k++) {
                final LinearLayout r = row();
                r.setGravity(Gravity.TOP);
                final TextView dot = text("•", 17, R.color.accent);
                r.addView(dot, new LinearLayout.LayoutParams(dp(20),
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                r.addView(text(items.optString(k), 17, R.color.on_background),
                        new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(6);
                p.addView(r, lp);
            }
        }
        final JSONArray steps = card.optJSONArray("steps");
        if (steps != null && steps.length() > 0) {
            p.addView(divider());
            final String stepsTitle = card.optString("steps_title");
            if (!stepsTitle.isEmpty()) {
                final TextView head = text(stepsTitle, 14, R.color.accent);
                head.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                p.addView(head);
            }
            for (int k = 0; k < steps.length() && k < 20; k++) {
                final LinearLayout r = row();
                r.setGravity(Gravity.TOP);
                final TextView num = text(String.valueOf(k + 1), 14, R.color.on_accent);
                num.setGravity(Gravity.CENTER);
                num.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                final android.graphics.drawable.GradientDrawable circle =
                        new android.graphics.drawable.GradientDrawable();
                circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                circle.setColor(mContext.getColor(R.color.accent));
                num.setBackground(circle);
                r.addView(num, new LinearLayout.LayoutParams(dp(26), dp(26)));
                final TextView t = text(steps.optString(k), 17, R.color.on_background);
                final LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                tLp.setMarginStart(dp(12));
                r.addView(t, tLp);
                final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(k == 0 ? 8 : 12);
                p.addView(r, lp);
            }
        }
        final String source = card.optString("source");
        if (!source.isEmpty()) {
            final TextView s = text(source, 12, R.color.on_background_quiet);
            s.setPadding(0, dp(14), 0, 0);
            p.addView(s);
        }
        return p;
    }

    // ---------------------------------------------------------------- settings changed

    private static int glyph(String name) {
        switch (name) {
            case "volume": return R.drawable.ic_volume;
            case "brightness": return R.drawable.ic_brightness;
            case "wifi": return R.drawable.ic_wifi;
            case "bluetooth": return R.drawable.ic_bluetooth;
            case "dnd": return R.drawable.ic_dnd;
            case "dark": return R.drawable.ic_dark;
            default: return R.drawable.ic_settings;
        }
    }

    /** Volume or brightness as it is now: its symbol, the number and a bar. */
    private View level(JSONObject card) {
        final LinearLayout p = panel();
        final LinearLayout r = row();
        r.addView(icon(glyph(card.optString("icon")), 28));
        final TextView label = text(card.optString("label"), 17, R.color.on_background);
        final LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        lLp.setMarginStart(dp(14));
        r.addView(label, lLp);
        final int percent = Math.max(0, Math.min(100, card.optInt("percent")));
        final TextView value = text(percent + " %", 28, R.color.on_background);
        value.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        r.addView(value);
        p.addView(r);
        final android.widget.ProgressBar bar = new android.widget.ProgressBar(mContext, null,
                android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(percent);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(
                mContext.getColor(R.color.accent)));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(
                mContext.getColor(R.color.accent_tonal)));
        bar.setScaleY(2f);
        final LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(12);
        p.addView(bar, bLp);
        return p;
    }

    /** Wi-Fi, Bluetooth, do not disturb, dark mode: its symbol and whether it is on now. */
    private View toggle(JSONObject card) {
        final LinearLayout p = panel();
        final LinearLayout r = row();
        final boolean on = card.optBoolean("on");
        final ImageView i = icon(glyph(card.optString("icon")), 28);
        i.setAlpha(on ? 1f : 0.45f);
        r.addView(i);
        final TextView label = text(card.optString("label"), 17, R.color.on_background);
        final LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        lLp.setMarginStart(dp(14));
        r.addView(label, lLp);
        final TextView state = text(mContext.getString(on ? R.string.card_on : R.string.card_off),
                15, on ? R.color.on_accent : R.color.on_background_quiet);
        state.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        state.setBackgroundResource(on ? R.drawable.pill_accent : R.drawable.pill_tonal);
        state.setPadding(dp(16), dp(6), dp(16), dp(6));
        r.addView(state);
        p.addView(r);
        return p;
    }

    static JSONObject levelCard(String icon, String label, int percent) {
        try {
            return new JSONObject().put("type", "level").put("icon", icon).put("label", label)
                    .put("percent", percent);
        } catch (JSONException e) {
            return null;
        }
    }

    static JSONObject switchCard(String icon, String label, boolean on) {
        try {
            return new JSONObject().put("type", "switch").put("icon", icon).put("label", label)
                    .put("on", on);
        } catch (JSONException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- Home Assistant

    /**
     * Things in the house to adjust by hand after the answer: up to three as their own card
     * (a light with its brightness, the heating with - and +, blinds with their position),
     * more as one list by area with a switch each. Locks, doors, gates and alarms get no
     * switch: those go by voice, with the question first.
     */
    private View home(JSONObject card) {
        final JSONArray things = card.optJSONArray("things");
        if (things == null || things.length() == 0) {
            return null;
        }
        if (card.optBoolean("list") || things.length() > 3) {
            return homeList(things);
        }
        final LinearLayout all = new LinearLayout(mContext);
        all.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < things.length(); i++) {
            final JSONObject t = things.optJSONObject(i);
            if (t != null) {
                all.addView(homeThing(t));
            }
        }
        return all;
    }

    private View homeThing(JSONObject t) {
        final LinearLayout p = panel();
        final String domain = t.optString("domain");
        final LinearLayout r = row();
        final ImageView i = icon(homeGlyph(t), 24);
        i.setBackgroundResource(R.drawable.pill_tonal);
        i.setPadding(dp(8), dp(8), dp(8), dp(8));
        r.addView(i, new LinearLayout.LayoutParams(dp(40), dp(40)));
        final LinearLayout words = new LinearLayout(mContext);
        words.setOrientation(LinearLayout.VERTICAL);
        final TextView name = text(t.optString("name"), 16, R.color.on_background);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        words.addView(name);
        final TextView sub = text(homeSub(t, true), 13, R.color.on_background_quiet);
        words.addView(sub);
        final LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        wLp.setMarginStart(dp(12));
        r.addView(words, wLp);
        final TextView note = text(mContext.getString(R.string.card_home_stuck), 13,
                R.color.on_background);
        note.setBackgroundResource(R.drawable.pill_tonal);
        note.setPadding(dp(12), dp(6), dp(12), dp(6));
        note.setVisibility(t.optBoolean("stuck") ? View.VISIBLE : View.GONE);
        if (switchable(t)) {
            r.addView(homeSwitch(t, sub, note));
        }
        p.addView(r);
        if ("light".equals(domain) && t.optBoolean("dims")) {
            p.addView(slider(t, t.optInt("brightness", 0), "light", "turn_on",
                    "brightness_pct", sub, note));
        } else if ("cover".equals(domain) && t.has("position") && t.optBoolean("free")) {
            p.addView(slider(t, t.optInt("position", 0), "cover", "set_cover_position",
                    "position", sub, note));
        } else if ("climate".equals(domain) && t.has("target")) {
            p.addView(thermostat(t, sub, note));
        }
        final LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nLp.topMargin = dp(10);
        p.addView(note, nLp);
        return p;
    }

    private View homeList(JSONArray things) {
        final LinearLayout p = panel();
        String area = null;
        for (int i = 0; i < things.length(); i++) {
            final JSONObject t = things.optJSONObject(i);
            if (t == null) {
                continue;
            }
            final String a = t.optString("area");
            if (!a.equals(area)) {
                area = a;
                final TextView head = text((a.isEmpty() ? mContext.getString(
                        R.string.card_home_no_area) : a).toUpperCase(Locale.getDefault()), 12,
                        R.color.on_background_quiet);
                head.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                head.setLetterSpacing(0.04f);
                head.setPadding(0, i == 0 ? 0 : dp(10), 0, dp(2));
                p.addView(head);
            }
            final LinearLayout r = row();
            r.setPadding(0, dp(8), 0, dp(8));
            final LinearLayout words = new LinearLayout(mContext);
            words.setOrientation(LinearLayout.VERTICAL);
            final TextView name = text(t.optString("name"), 16, R.color.on_background);
            name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            words.addView(name);
            final TextView sub = text(homeSub(t, false), 13, R.color.on_background_quiet);
            words.addView(sub);
            r.addView(words, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (switchable(t)) {
                r.addView(homeSwitch(t, sub, null));
            }
            p.addView(r);
        }
        return p;
    }

    /** What may get a switch: not locks, doors, gates, alarms, nor what only reports. */
    private static boolean switchable(JSONObject t) {
        switch (t.optString("domain")) {
            case "light": case "switch": case "fan": case "input_boolean": case "climate":
            case "media_player": case "vacuum": case "humidifier":
                return !"unavailable".equals(t.optString("state"));
            default:
                return false;
        }
    }

    private static boolean isOn(JSONObject t) {
        final String s = t.optString("state");
        switch (t.optString("domain")) {
            case "climate": return !"off".equals(s);
            case "media_player": return "playing".equals(s);
            case "vacuum": return "cleaning".equals(s);
            default: return "on".equals(s);
        }
    }

    private int homeGlyph(JSONObject t) {
        switch (t.optString("domain")) {
            case "light": return R.drawable.ic_bulb;
            case "climate": return R.drawable.ic_thermo;
            case "cover": return R.drawable.ic_blinds;
            case "media_player": return R.drawable.ic_music;
            default: return R.drawable.ic_home;
        }
    }

    /** "Wohnzimmer · an · 80 %", "Wohnzimmer · heizt · jetzt 20,5°". */
    private String homeSub(JSONObject t, boolean withArea) {
        final StringBuilder b = new StringBuilder();
        if (withArea && !t.optString("area").isEmpty()) {
            b.append(t.optString("area")).append(" · ");
        }
        b.append(stateWord(t.optString("domain"), t.optString("state")));
        if ("light".equals(t.optString("domain")) && isOn(t) && t.has("brightness")) {
            b.append(" · ").append(t.optInt("brightness")).append(" %");
        }
        if (t.has("current")) {
            b.append(" · ").append(mContext.getString(R.string.card_home_now,
                    degrees(t.optDouble("current"))));
        }
        if (t.has("title")) {
            b.append(" · „").append(t.optString("title")).append('“');
        }
        return b.toString();
    }

    private String stateWord(String domain, String state) {
        final int res;
        switch (state) {
            case "on": res = "binary_sensor".equals(domain) ? R.string.ha_state_open_on
                    : R.string.ha_state_on; break;
            case "off": res = "binary_sensor".equals(domain) ? R.string.ha_state_closed_off
                    : R.string.ha_state_off; break;
            case "open": case "opening": res = R.string.ha_state_open; break;
            case "closed": case "closing": res = R.string.ha_state_closed; break;
            case "playing": res = R.string.ha_state_playing; break;
            case "paused": case "idle": res = R.string.ha_state_paused; break;
            case "heat": res = R.string.ha_state_heat; break;
            case "cool": res = R.string.ha_state_cool; break;
            case "auto": case "heat_cool": res = R.string.ha_state_auto; break;
            case "cleaning": res = R.string.ha_state_cleaning; break;
            case "docked": case "returning": res = R.string.ha_state_docked; break;
            case "locked": res = R.string.ha_state_locked; break;
            case "unlocked": res = R.string.ha_state_unlocked; break;
            case "unavailable": res = R.string.ha_state_unavailable; break;
            default: return state;
        }
        return mContext.getString(res);
    }

    private String degrees(double d) {
        return String.format(Locale.getDefault(), d == Math.floor(d) ? "%.0f°" : "%.1f°", d);
    }

    private android.content.res.ColorStateList accentStates() {
        return new android.content.res.ColorStateList(new int[][] {
                {android.R.attr.state_checked}, {}}, new int[] {
                mContext.getColor(R.color.accent), mContext.getColor(R.color.accent_tonal)});
    }

    private View homeSwitch(JSONObject t, TextView sub, TextView note) {
        final android.widget.Switch s = new android.widget.Switch(mContext);
        s.setChecked(isOn(t));
        s.setTrackTintList(accentStates());
        s.setContentDescription(t.optString("name"));
        s.setOnCheckedChangeListener((b, on) -> {
            final String domain = t.optString("domain");
            final String service;
            switch (domain) {
                case "media_player": service = on ? "media_play" : "media_pause"; break;
                case "vacuum": service = on ? "start" : "return_to_base"; break;
                default: service = on ? "turn_on" : "turn_off";
            }
            homeCall(t, domain, service, new JSONObject(), b, note);
        });
        return s;
    }

    private View slider(JSONObject t, int value, String domain, String service, String key,
            TextView sub, TextView note) {
        final LinearLayout r = row();
        final android.widget.SeekBar bar = new android.widget.SeekBar(mContext);
        bar.setMax(100);
        bar.setProgress(value);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(
                mContext.getColor(R.color.accent)));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(
                mContext.getColor(R.color.accent_tonal)));
        bar.setThumbTintList(android.content.res.ColorStateList.valueOf(
                mContext.getColor(R.color.accent)));
        bar.setContentDescription(t.optString("name"));
        final TextView number = text(value + " %", 15, R.color.on_background);
        number.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        number.setMinWidth(dp(52));
        number.setGravity(Gravity.END);
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(android.widget.SeekBar s, int p, boolean user) {
                number.setText(p + " %");
            }

            @Override
            public void onStartTrackingTouch(android.widget.SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(android.widget.SeekBar s) {
                try {
                    homeCall(t, domain, service, new JSONObject().put(key, s.getProgress()),
                            s, note);
                } catch (JSONException ignored) {
                }
            }
        });
        r.addView(bar, new LinearLayout.LayoutParams(0, dp(44), 1));
        r.addView(number);
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        r.setLayoutParams(lp);
        return r;
    }

    /** The heating's - and +: half a degree each, sent once the taps have settled. */
    private View thermostat(JSONObject t, TextView sub, TextView note) {
        final LinearLayout r = row();
        r.setGravity(Gravity.CENTER);
        final double step = t.optDouble("step", 0.5);
        final double[] target = {t.optDouble("target")};
        final TextView value = text(degrees(target[0]), 32, R.color.on_background);
        value.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        value.setGravity(Gravity.CENTER);
        value.setMinWidth(dp(110));
        final Runnable send = () -> {
            try {
                homeCall(t, "climate", "set_temperature",
                        new JSONObject().put("temperature", target[0]), value, note);
            } catch (JSONException ignored) {
            }
        };
        final Handler main = new Handler(Looper.getMainLooper());
        for (int sign : new int[] {-1, 1}) {
            final TextView b = text(sign < 0 ? "−" : "+", 24, R.color.accent);
            b.setGravity(Gravity.CENTER);
            b.setBackgroundResource(R.drawable.pill_tonal);
            b.setContentDescription(mContext.getString(sign < 0 ? R.string.card_home_cooler
                    : R.string.card_home_warmer));
            b.setOnClickListener(v -> {
                target[0] = Math.max(t.optDouble("min", 5), Math.min(t.optDouble("max", 30),
                        target[0] + sign * step));
                value.setText(degrees(target[0]));
                main.removeCallbacks(send);
                main.postDelayed(send, 900);
            });
            final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(48), dp(48));
            if (sign < 0) {
                r.addView(b, lp);
                r.addView(value);
            } else {
                r.addView(b, lp);
            }
        }
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        r.setLayoutParams(lp);
        return r;
    }

    /**
     * A tap's call to Home Assistant, off the main thread. The user's own tap, so nothing is
     * asked; at the lock screen only light, sound, warmth and air, as by voice.
     */
    private void homeCall(JSONObject t, String domain, String service, JSONObject data,
            View source, TextView note) {
        final String id = t.optString("id");
        if (Tools.locked(mContext) && !t.optBoolean("free")) {
            return;
        }
        final Context context = mContext.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            boolean ok;
            try {
                data.put("entity_id", id);
                HomeAssistant.callNow(context, domain, service, data.toString());
                ok = true;
            } catch (IOException | JSONException e) {
                Log.w(TAG, "home card: " + e.getMessage());
                ok = false;
            }
            final boolean done = ok;
            main.post(() -> {
                if (note != null) {
                    note.setText(done ? "" : mContext.getString(R.string.card_home_failed));
                    note.setVisibility(done ? View.GONE : View.VISIBLE);
                }
            });
        }).start();
    }

    static JSONObject homeCard(List<JSONObject> things, boolean list) {
        try {
            return new JSONObject().put("type", "home").put("list", list)
                    .put("things", new JSONArray(things));
        } catch (JSONException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- for the tools

    /** A list card of reminders or appointments: rows of a time and a text. */
    static JSONObject listCard(String icon, List<String[]> rows) {
        try {
            final JSONArray a = new JSONArray();
            for (String[] row : rows) {
                a.put(new JSONObject().put("time", row[0]).put("text", row[1]));
            }
            return new JSONObject().put("type", "list").put("icon", icon).put("rows", a);
        } catch (JSONException e) {
            return null;
        }
    }

    static JSONObject mediaCard() {
        try {
            return new JSONObject().put("type", "media");
        } catch (JSONException e) {
            return null;
        }
    }

    /** "Tue 15:00" or, today, "15:00", in the user's way of writing times. */
    static String when(Context context, long at) {
        return Reminders.shortTime(context, at, System.currentTimeMillis());
    }
}
