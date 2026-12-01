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
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The news, as Alexa's briefing has them, but summed up by the model: the headlines of a
 * public broadcaster's RSS feed - ORF in Austria, Tagesschau in Germany, SRF in
 * Switzerland, BBC elsewhere - or of a feed the user sets.
 */
final class News {

    private News() {
    }

    /** The feed for where the tablet is: by its time zone and language. */
    static String feed(Context context) {
        final String own = Prefs.string(context, Prefs.NEWS_URL);
        if (!own.isEmpty()) {
            return own;
        }
        final String zone = TimeZone.getDefault().getID();
        final String lang = Locale.getDefault().getLanguage();
        if ("Europe/Vienna".equals(zone)) {
            return "https://rss.orf.at/news.xml";
        }
        if ("Europe/Zurich".equals(zone)) {
            return "https://www.srf.ch/news/bnf/rss/1646";
        }
        if ("de".equals(lang)) {
            return "https://www.tagesschau.de/xml/rss2/";
        }
        return "https://feeds.bbci.co.uk/news/rss.xml";
    }

    static Tools.Result headlines(Context context, String topic) {
        final Tools.Result found = read(context, topic);
        // Nothing on the topic among the headlines: the latest ones instead, said so.
        if (topic != null && !topic.trim().isEmpty() && found.content.startsWith("no news")) {
            final Tools.Result all = read(context, null);
            if (all.content.startsWith("headlines")) {
                return new Tools.Result("nothing about " + topic.trim() + " in the headlines;"
                        + " the latest instead. " + all.content, all.chip, all.card);
            }
        }
        return found;
    }

    /** When a feed says an item came out: RSS, Atom and Dublin Core write it differently. */
    private static long time(String s) {
        if (s == null || s.trim().isEmpty()) {
            return 0;
        }
        final String t = s.trim();
        final String[] forms = {"EEE, d MMM yyyy HH:mm:ss Z", "EEE, d MMM yyyy HH:mm Z",
                "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
                "yyyy-MM-dd'T'HH:mm:ss'Z'"};
        for (String f : forms) {
            try {
                final java.text.SimpleDateFormat p = new java.text.SimpleDateFormat(f,
                        Locale.ENGLISH);
                if (f.endsWith("'Z'")) {
                    p.setTimeZone(TimeZone.getTimeZone("UTC"));
                }
                return p.parse(t).getTime();
            } catch (java.text.ParseException | IllegalArgumentException e) {
                // the next form
            }
        }
        return 0;
    }

    private static final java.util.regex.Pattern IMG = java.util.regex.Pattern.compile(
            "<img[^>]+src=[\"']([^\"']+)[\"']", java.util.regex.Pattern.CASE_INSENSITIVE);

    private static Tools.Result read(Context context, String topic) {
        final StringBuilder out = new StringBuilder();
        final String address = feed(context);
        final org.json.JSONArray items = new org.json.JSONArray();
        try {
            final HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(10000);
            c.setRequestProperty("User-Agent", "ON-FireAI");
            try (InputStream in = c.getInputStream()) {
                final XmlPullParser p = Xml.newPullParser();
                p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
                p.setInput(in, null);
                String title = null;
                String text = null;
                String link = null;
                String image = null;
                long at = 0;
                boolean inItem = false;
                int n = 0;
                // Any word of the topic (of four letters or more) is enough: "Wien Wetter"
                // finds a headline about Vienna.
                final java.util.List<String> want = new java.util.ArrayList<>();
                for (String w : (topic == null ? "" : topic).toLowerCase(Locale.ROOT)
                        .split("[^\\p{L}\\p{N}]+")) {
                    if (w.length() >= 4) {
                        want.add(w);
                    }
                }
                for (int e = p.getEventType(); e != XmlPullParser.END_DOCUMENT && n < 12;
                        e = p.next()) {
                    if (e == XmlPullParser.START_TAG) {
                        final String tag = p.getName();
                        if ("item".equals(tag) || "entry".equals(tag)) {
                            inItem = true;
                            title = null;
                            text = null;
                            link = null;
                            image = null;
                            at = 0;
                        } else if (inItem && "title".equals(tag)) {
                            title = p.nextText().trim();
                        } else if (inItem && "link".equals(tag)) {
                            // Atom has it as an attribute, RSS as the text.
                            final String href = p.getAttributeValue(null, "href");
                            if (href != null) {
                                if (link == null || "alternate".equals(
                                        p.getAttributeValue(null, "rel"))) {
                                    link = href;
                                }
                            } else {
                                link = p.nextText().trim();
                            }
                        } else if (inItem && ("pubDate".equals(tag) || "dc:date".equals(tag)
                                || "published".equals(tag) || "updated".equals(tag))) {
                            final long t = time(p.nextText());
                            if (at == 0) {
                                at = t;
                            }
                        } else if (inItem && ("media:thumbnail".equals(tag)
                                || "media:content".equals(tag) || "enclosure".equals(tag))) {
                            final String url = p.getAttributeValue(null, "url");
                            final String type = p.getAttributeValue(null, "type");
                            final String medium = p.getAttributeValue(null, "medium");
                            if (image == null && url != null && (type == null
                                    || type.startsWith("image")) && (medium == null
                                    || "image".equals(medium))) {
                                image = url;
                            }
                        } else if (inItem && ("description".equals(tag)
                                || "summary".equals(tag) || "content:encoded".equals(tag)
                                || "content".equals(tag))) {
                            final String html = p.nextText();
                            final java.util.regex.Matcher m = IMG.matcher(html);
                            if (image == null && m.find()) {
                                image = m.group(1);
                            }
                            if (text == null || "description".equals(tag)
                                    || "summary".equals(tag)) {
                                final String plain = html.replaceAll("<[^>]+>", " ")
                                        .replaceAll("\\s+", " ").trim();
                                if (!plain.isEmpty()) {
                                    text = plain;
                                }
                            }
                        }
                    } else if (e == XmlPullParser.END_TAG && inItem
                            && ("item".equals(p.getName()) || "entry".equals(p.getName()))) {
                        inItem = false;
                        if (title == null) {
                            continue;
                        }
                        final String all = (title + " " + (text == null ? "" : text))
                                .toLowerCase(Locale.ROOT);
                        boolean match = want.isEmpty();
                        for (String w : want) {
                            match |= all.contains(w);
                        }
                        if (!match) {
                            continue;
                        }
                        out.append("- ").append(title);
                        if (text != null && !text.isEmpty()) {
                            out.append(": ").append(text.length() > 220
                                    ? text.substring(0, 220) + "…" : text);
                        }
                        out.append('\n');
                        n++;
                        if (items.length() < 8) {
                            final org.json.JSONObject item = new org.json.JSONObject()
                                    .put("title", title).put("at", at);
                            if (link != null && link.startsWith("http")) {
                                item.put("url", link);
                            }
                            if (image != null && image.startsWith("http")) {
                                item.put("image", image);
                            }
                            items.put(item);
                        }
                    }
                }
            } finally {
                c.disconnect();
            }
        } catch (Exception e) {
            return new Tools.Result("error: news: " + LlmClient.describe(context, e), null);
        }
        if (out.length() == 0) {
            return new Tools.Result("no news" + (topic == null || topic.isEmpty() ? ""
                    : " about " + topic), null);
        }
        pictures(items);
        org.json.JSONObject card = null;
        try {
            card = new org.json.JSONObject().put("type", "news").put("source", name(address))
                    .put("items", items);
        } catch (org.json.JSONException ignored) {
            // no card then
        }
        return new Tools.Result("headlines from " + host(address) + ":\n" + out
                + "The headlines are shown as a list with pictures; say the few that matter"
                + " most in short sentences, not all of them.",
                context.getString(R.string.chip_news), card);
    }

    /**
     * Feeds without pictures (ORF's has none): each article's own preview picture, read from
     * the start of its page, all at once and within 3 s; an item without one stays without.
     */
    private static void pictures(org.json.JSONArray items) {
        final java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(4);
        final java.util.List<java.util.concurrent.Future<?>> jobs = new java.util.ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            final org.json.JSONObject it = items.optJSONObject(i);
            final String url = it == null ? "" : it.optString("url");
            if (it == null || it.has("image") || url.isEmpty()) {
                continue;
            }
            jobs.add(pool.submit(() -> {
                try {
                    final String image = WebSearch.image(head(url), url);
                    if (!image.isEmpty()) {
                        synchronized (items) {
                            it.put("image", image);
                        }
                    }
                } catch (Exception e) {
                    // no picture for this one
                }
            }));
        }
        final long until = System.currentTimeMillis() + 3000;
        for (java.util.concurrent.Future<?> f : jobs) {
            try {
                f.get(Math.max(1, until - System.currentTimeMillis()),
                        java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                // too slow: without
            }
        }
        pool.shutdownNow();
        // A picture that several articles share is the sender's stand-in (ORF's graphic),
        // not a photo of the story: left out.
        final java.util.Map<String, Integer> count = new java.util.HashMap<>();
        for (int i = 0; i < items.length(); i++) {
            final String image = items.optJSONObject(i).optString("image");
            if (!image.isEmpty()) {
                count.merge(image, 1, Integer::sum);
            }
        }
        for (int i = 0; i < items.length(); i++) {
            final org.json.JSONObject it = items.optJSONObject(i);
            final Integer n = count.get(it.optString("image"));
            if (n != null && n > 1) {
                it.remove("image");
            }
        }
    }

    /** The first 96 KB of a page: the preview picture is named in its head. */
    private static String head(String address) throws java.io.IOException {
        final HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(2500);
        c.setReadTimeout(2500);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 9) ON-FireAI");
        try (InputStream in = c.getInputStream()) {
            final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            final byte[] buf = new byte[8192];
            for (int n; out.size() < 96 * 1024 && (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
            }
            return out.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    /** The feed's sender as people call it: "ORF", "tagesschau", "BBC". */
    private static String name(String address) {
        final String h = host(address) == null ? "" : host(address).toLowerCase(Locale.ROOT);
        if (h.contains("orf.at")) return "ORF";
        if (h.contains("tagesschau")) return "tagesschau";
        if (h.contains("srf.ch")) return "SRF";
        if (h.contains("bbc")) return "BBC";
        final String[] parts = h.replaceFirst("^(www|rss|feeds?)\\.", "").split("\\.");
        return parts.length > 0 ? parts[0] : h;
    }

    private static String host(String address) {
        return android.net.Uri.parse(address).getHost();
    }
}
