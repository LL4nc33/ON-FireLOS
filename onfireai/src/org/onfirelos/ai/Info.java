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
import org.json.JSONException;
import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Locale;

/**
 * The info card: a recipe, a person, a place, a thing explained - shown with a picture, its
 * key facts, lists and steps, as a phone's assistant shows them. The model writes the
 * content; the picture is looked up here.
 */
final class Info {

    private static final String TAG = "ONFireAI";

    private Info() {
    }

    static Tools.Result show(Context context, JSONObject args) {
        final String title = args.optString("title").trim();
        if (title.isEmpty()) {
            return new Tools.Result("error: the card needs a title", null);
        }
        try {
            final JSONObject card = new JSONObject().put("type", "info").put("title", title)
                    .put("subtitle", args.optString("subtitle"))
                    .put("steps_title", args.optString("steps_title"))
                    .put("source", args.optString("source"));
            final JSONArray facts = new JSONArray();
            final JSONArray f = args.optJSONArray("facts");
            for (int i = 0; f != null && i < f.length() && facts.length() < 8; i++) {
                final JSONObject o = f.optJSONObject(i);
                if (o != null && !o.optString("value").isEmpty()) {
                    facts.put(new JSONObject().put("label", o.optString("label"))
                            .put("value", o.optString("value")));
                }
            }
            card.put("facts", facts);
            final JSONArray sections = args.optJSONArray("sections");
            card.put("sections", sections == null ? new JSONArray() : sections);
            final JSONArray steps = args.optJSONArray("steps");
            card.put("steps", steps == null ? new JSONArray() : steps);
            final String query = args.optString("image_query", title).trim();
            String[] picture = picture(context, query.isEmpty() ? title : query);
            // "Kürbiscremesuppe Teller" finds nothing on Wikipedia, "Kürbiscremesuppe" does.
            if (picture == null && !query.equalsIgnoreCase(title)) {
                picture = picture(context, title);
            }
            if (picture != null) {
                card.put("image", picture[0]).put("image_full", picture[1])
                        .put("image_source", picture[2]);
            }
            Log.i(TAG, "info card: " + title + (picture == null ? ", no picture"
                    : ", picture from " + picture[2]));
            return new Tools.Result("The card is shown" + (picture == null ? "" : " with a"
                    + " picture") + ". Now say only the gist in one or two short sentences (for"
                    + " a recipe: what it is and how long it takes); the details are on the"
                    + " card, do not read them out.", title, card);
        } catch (JSONException e) {
            return new Tools.Result("error: " + e.getMessage(), null);
        }
    }

    /**
     * {thumbnail, large picture, source}: from the user's own search (SearXNG) if set, which
     * finds dishes and products; else from Wikipedia, which has things, places and people.
     */
    private static String[] picture(Context context, String query) {
        final String searx = Prefs.string(context, Prefs.SEARCH_URL);
        if (!searx.isEmpty()) {
            try {
                String b = searx.contains("://") ? searx : "https://" + searx;
                while (b.endsWith("/")) {
                    b = b.substring(0, b.length() - 1);
                }
                final JSONArray results = new JSONObject(get(b + "/search?format=json"
                        + "&categories=images&q=" + URLEncoder.encode(query, "UTF-8")
                        + "&language=" + Locale.getDefault().getLanguage()))
                        .optJSONArray("results");
                for (int i = 0; results != null && i < results.length() && i < 10; i++) {
                    final JSONObject r = results.getJSONObject(i);
                    final String full = r.optString("img_src");
                    String thumb = r.optString("thumbnail_src");
                    if (!full.startsWith("http")) {
                        continue;
                    }
                    // A small thumbnail would look blurred as the card's large picture.
                    thumb = full;
                    String source = r.optString("source");
                    if (source.isEmpty()) {
                        source = android.net.Uri.parse(r.optString("url")).getHost();
                    }
                    return new String[] {thumb, full, source == null ? "" : source};
                }
            } catch (Exception e) {
                Log.w(TAG, "info picture: " + e);
            }
        }
        final Tools.Result found = Images.search(context, query);
        if (found.card != null) {
            final JSONArray images = found.card.optJSONArray("images");
            final JSONObject first = images == null ? null : images.optJSONObject(0);
            if (first != null) {
                return new String[] {first.optString("full"), first.optString("full"),
                        first.optString("source")};
            }
        }
        return null;
    }

    private static String get(String address) throws Exception {
        final HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(4000);
        c.setReadTimeout(6000);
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
