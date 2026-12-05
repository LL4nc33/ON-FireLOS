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
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pictures of a thing, shown as a row in the sheet like the videos: first the picture of the
 * matching Wikipedia article, then the photos inside that article in their order (chosen by
 * people for that very thing, with their captions), then from Wikimedia Commons. Free pictures
 * with their source, without a key.
 */
final class Images {

    /** Wikimedia asks every caller to say who it is. */
    static final String AGENT = "ON-FireAI/1.0 (ON-FireLOS tablet assistant)";
    private static final int MAX = 8;

    private Images() {
    }

    static Tools.Result search(Context context, String query) {
        return search(context, query, MAX);
    }

    /** With max 1 only the best picture is looked for, for the info card. */
    static Tools.Result search(Context context, String query, int max) {
        final String q = query == null ? "" : query.trim();
        if (q.isEmpty()) {
            return new Tools.Result("error: pictures of what?", null);
        }
        final JSONArray found = new JSONArray();
        final Set<String> seen = new HashSet<>();
        final String lang = Locale.getDefault().getLanguage();
        final String own = lang.isEmpty() ? "en" : lang;
        try {
            final String article = wikipedia(own, q, found, seen, max, false);
            if (article != null && found.length() < max) {
                // Leave room for a few from Commons, for some variety.
                article(own, article, found, seen, Math.max(1, max - 2));
            }
            if (found.length() < 3 && !"en".equals(own)) {
                // Searched in English a German word finds songs and people named after it
                // ("Polarlichter" found a singer), so here every hit has to be about it.
                wikipedia("en", q, found, seen, max, true);
            }
            if (found.length() < max) {
                commons(q, found, seen, max);
            }
        } catch (Exception e) {
            if (found.length() == 0) {
                return new Tools.Result("error: no pictures right now (" + e.getMessage()
                        + "); say so", null);
            }
        }
        if (found.length() == 0) {
            return new Tools.Result("no pictures found for " + q + "; say so", null);
        }
        JSONObject card = null;
        try {
            card = new JSONObject().put("type", "images").put("images", found);
        } catch (org.json.JSONException ignored) {
            // no card then
        }
        return new Tools.Result(found.length() + " pictures of " + q + " are shown as a row the"
                + " user can swipe and tap to see large. Say in a few words that they are there;"
                + " do not describe them.", context.getString(R.string.chip_images, q), card);
    }

    /** Adds the pictures of the matching articles and returns the best match, if any. */
    private static String wikipedia(String lang, String q, JSONArray found, Set<String> seen,
            int max, boolean strict) throws Exception {
        final JSONObject json = new JSONObject(get("https://" + lang + ".wikipedia.org/w/api.php"
                + "?action=query&format=json&generator=search&gsrlimit=8&prop=pageimages"
                + "&piprop=thumbnail&pithumbsize=960&gsrsearch=" + URLEncoder.encode(q, "UTF-8")));
        final JSONObject pages = json.optJSONObject("query") == null ? null
                : json.getJSONObject("query").optJSONObject("pages");
        if (pages == null) {
            return null;
        }
        // In the order of the search, not of the page ids.
        final JSONObject[] ordered = new JSONObject[16];
        for (Iterator<String> it = pages.keys(); it.hasNext(); ) {
            final JSONObject p = pages.getJSONObject(it.next());
            final int index = p.optInt("index", 15);
            if (index >= 0 && index < ordered.length && ordered[index] == null) {
                ordered[index] = p;
            }
        }
        String best = null;
        for (JSONObject p : ordered) {
            if (p == null) {
                continue;
            }
            // The best match always; the others only when they are about it ("Axolotl
            // Roadkill", a novel, brought its author's photo).
            if ((strict || p.optInt("index") > 1) && !about(p.optString("title"), q)) {
                continue;
            }
            if (best == null) {
                best = p.optString("title");
            }
            final JSONObject thumb = p.optJSONObject("thumbnail");
            if (thumb == null || found.length() >= max) {
                continue;
            }
            final String full = thumb.optString("source");
            // A video or a document has a still too, but it is no picture of the thing.
            if (!photo(full) || !seen.add(key(full))) {
                continue;
            }
            found.put(new JSONObject().put("full", full).put("thumb", smaller(full))
                    .put("title", p.optString("title")).put("source", "Wikipedia"));
        }
        return best;
    }

    /** The photos inside an article, in the order they stand there, with their captions. */
    private static void article(String lang, String title, JSONArray found, Set<String> seen,
            int max) throws Exception {
        final JSONArray items = new JSONObject(get("https://" + lang + ".wikipedia.org/api/rest_v1"
                + "/page/media-list/" + URLEncoder.encode(title.replace(' ', '_'), "UTF-8")))
                .optJSONArray("items");
        if (items == null) {
            return;
        }
        final List<String> files = new ArrayList<>();
        final Map<String, String> captions = new HashMap<>();
        for (int i = 0; i < items.length() && files.size() < 16; i++) {
            final JSONObject it = items.getJSONObject(i);
            final String file = it.optString("title").replace('_', ' ');
            // Maps, coats of arms and diagrams are PNG or SVG; only photos.
            if (!"image".equals(it.optString("type")) || !it.optBoolean("showInGallery", true)
                    || !file.matches("(?i).*\\.(jpe?g|webp)") || files.contains(file)) {
                continue;
            }
            files.add(file);
            final JSONObject caption = it.optJSONObject("caption");
            final String text = caption == null ? "" : caption.optString("text").trim();
            if (!text.isEmpty() && text.length() <= 140) {
                captions.put(file, text);
            }
        }
        if (files.isEmpty()) {
            return;
        }
        final JSONObject json = new JSONObject(get("https://" + lang + ".wikipedia.org/w/api.php"
                + "?action=query&format=json&prop=imageinfo&iiprop=url&iiurlwidth=960&titles="
                + URLEncoder.encode(TextUtils.join("|", files), "UTF-8")));
        final JSONObject pages = json.optJSONObject("query") == null ? null
                : json.getJSONObject("query").optJSONObject("pages");
        if (pages == null) {
            return;
        }
        final Map<String, String> urls = new HashMap<>();
        for (Iterator<String> it = pages.keys(); it.hasNext(); ) {
            final JSONObject p = pages.getJSONObject(it.next());
            final JSONArray info = p.optJSONArray("imageinfo");
            if (info != null && info.length() > 0) {
                urls.put(p.optString("title"), info.getJSONObject(0).optString("thumburl"));
            }
        }
        for (String file : files) {
            final String full = urls.get(file);
            if (found.length() >= max || full == null || !photo(full) || !seen.add(key(full))) {
                continue;
            }
            final String caption = captions.get(file);
            found.put(new JSONObject().put("full", full).put("thumb", smaller(full))
                    .put("title", caption != null ? caption : title).put("source", "Wikipedia"));
        }
    }

    private static void commons(String q, JSONArray found, Set<String> seen, int max)
            throws Exception {
        final JSONObject json = new JSONObject(get("https://commons.wikimedia.org/w/api.php"
                + "?action=query&format=json&generator=search&gsrnamespace=6&gsrlimit=12"
                + "&prop=imageinfo&iiprop=url&iiurlwidth=960&gsrsearch="
                + URLEncoder.encode(q + " filetype:bitmap", "UTF-8")));
        final JSONObject pages = json.optJSONObject("query") == null ? null
                : json.getJSONObject("query").optJSONObject("pages");
        if (pages == null) {
            return;
        }
        final JSONObject[] ordered = new JSONObject[16];
        for (Iterator<String> it = pages.keys(); it.hasNext(); ) {
            final JSONObject p = pages.getJSONObject(it.next());
            final int index = p.optInt("index", 15);
            if (index >= 0 && index < ordered.length && ordered[index] == null) {
                ordered[index] = p;
            }
        }
        for (JSONObject p : ordered) {
            final JSONArray info = p == null ? null : p.optJSONArray("imageinfo");
            if (info == null || info.length() == 0 || found.length() >= max
                    || !about(p.optString("title"), q)) {
                continue;
            }
            final String full = info.getJSONObject(0).optString("thumburl");
            if (full.isEmpty() || !photo(full) || !seen.add(key(full))) {
                continue;
            }
            found.put(new JSONObject().put("full", full).put("thumb", smaller(full))
                    .put("title", p.optString("title").replaceFirst("^File:", "")
                            .replaceFirst("\\.[A-Za-z]{3,4}$", ""))
                    .put("source", "Wikimedia Commons"));
        }
    }

    /** Whether a title names what was asked for: all its longer words, in any form. */
    static boolean about(String title, String query) {
        final String t = title.toLowerCase(Locale.ROOT).replace('ß', 's').replace("ss", "s");
        for (String w : query.toLowerCase(Locale.ROOT).replace('ß', 's').replace("ss", "s")
                .split("[^\\p{L}\\p{N}]+")) {
            // The stem: "Großglockners", "Stephansdoms" are the same thing.
            if (w.length() >= 4 && !t.contains(w.length() > 6 ? w.substring(0, w.length() - 2)
                    : w)) {
                return false;
            }
        }
        return true;
    }

    /**
     * A photo: JPEG or WebP, scaled under /thumb/ or an original that is small already (then
     * Wikimedia hands out no scaled copy). Maps, coats of arms and diagrams (PNG, SVG), videos
     * and documents are left out.
     */
    private static boolean photo(String url) {
        final String path = url.replaceFirst("\\?.*", "");
        // For a scaled copy the original's name counts: a video's still is a .jpg as well.
        return path.contains("/thumb/") ? path.matches("(?i).*\\.(jpe?g|webp)/[^/]*")
                : path.matches("(?i).*\\.(jpe?g|webp)");
    }

    /** The same thumbnail, 500 wide (one of the widths Wikimedia makes), for the row. */
    private static String smaller(String url) {
        return url.contains("/thumb/") ? url.replaceFirst("/(\\d+)px-", "/500px-") : url;
    }

    /** The file behind a picture address, whatever its size, so it is shown only once. */
    private static String key(String url) {
        return url.replaceFirst("\\?.*", "").replaceFirst("/\\d+px-[^/]*$", "")
                .replace("/thumb/", "/").replaceFirst("^https?://[^/]+", "");
    }

    private static String get(String address) throws IOException {
        return Net.get(address, 5000, 8000, AGENT);
    }
}
