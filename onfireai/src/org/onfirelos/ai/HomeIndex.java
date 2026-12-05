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

import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The things in the house as one list: each with its name, its area and floor, the aliases
 * set up for voice, and its state. Found by the words one says ("Küche", "Kueche",
 * "das große Licht"), not only by the name Home Assistant shows.
 *
 * Areas and floors come from a template (/api/template, which takes an admin's token;
 * with another the live context below gives the areas). Aliases, and which things are
 * exposed to voice assistants at all, only Home Assistant's own MCP server tells
 * (GetLiveContext at /api/mcp/assist, Home Assistant 2025.2 and later); when it is there,
 * only the exposed things are listed, as the user chose in Home Assistant.
 */
final class HomeIndex {

    private static final String TAG = "ONFireAI";
    /** Fresh enough for one conversation; a switch empties it at once. */
    private static final long FRESH = 20_000;
    /** Asked whether the MCP server is there again after this long. */
    private static final long MCP_RETRY = 10 * 60_000;

    /** The areas and floors of all things: [entity id, area, floor] each. */
    private static final String TEMPLATE = "{% set ns = namespace(o=[]) %}"
            + "{% for s in states %}{% set ns.o = ns.o + [[s.entity_id,"
            + " area_name(s.entity_id) or '', floor_name(s.entity_id) or '']] %}"
            + "{% endfor %}{{ ns.o | tojson }}";
    /** The same for Home Assistant before floors (2024.1). */
    private static final String TEMPLATE_NO_FLOORS = TEMPLATE.replace(
            "floor_name(s.entity_id) or ''", "''");

    static final class Thing {
        String id = "";
        String domain = "";
        String name = "";
        String area = "";
        String floor = "";
        String state = "";
        JSONObject attrs = new JSONObject();
        final List<String> aliases = new ArrayList<>();

        /** All one may call it by, plain (see plain()). */
        String words() {
            final StringBuilder b = new StringBuilder(plain(id.replace('_', ' ')
                    .replace('.', ' '))).append(' ').append(plain(name));
            for (String a : aliases) {
                b.append(' ').append(plain(a));
            }
            return b.toString();
        }

        String deviceClass() {
            return attrs.optString("device_class");
        }
    }

    private static List<Thing> sThings;
    private static long sAt;
    private static String sFor = "";
    private static long sMcpCheckedAt;
    private static boolean sMcp;

    private HomeIndex() {
    }

    /**
     * Lowercase, umlauts written out, other accents dropped, everything but letters and
     * digits a space: "Küche", "Kueche" and "KÜCHE" become "kueche".
     */
    static String plain(String s) {
        if (s == null) {
            return "";
        }
        String t = s.toLowerCase(Locale.ROOT).replace("ä", "ae").replace("ö", "oe")
                .replace("ü", "ue").replace("ß", "ss");
        t = Normalizer.normalize(t, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return t.replaceAll("[^a-z0-9]+", " ").trim();
    }

    /** Forgets the list, so the next look sees what a switch changed. */
    static synchronized void stale() {
        sThings = null;
    }

    /** Whether Home Assistant's own MCP server answered (for the settings). */
    static synchronized boolean viaMcp() {
        return sMcp;
    }

    static synchronized List<Thing> all(Context context) throws IOException, JSONException {
        final String key = Prefs.string(context, Prefs.HA_URL);
        if (sThings != null && key.equals(sFor)
                && System.currentTimeMillis() - sAt < FRESH) {
            return sThings;
        }
        final Map<String, Thing> things = new java.util.LinkedHashMap<>();
        final JSONArray states = new JSONArray(HomeAssistant.request(context, "GET",
                "/api/states", null));
        for (int i = 0; i < states.length(); i++) {
            final JSONObject s = states.getJSONObject(i);
            final Thing t = new Thing();
            t.id = s.optString("entity_id");
            t.domain = t.id.contains(".") ? t.id.substring(0, t.id.indexOf('.')) : "";
            t.state = s.optString("state");
            if (s.optJSONObject("attributes") != null) {
                t.attrs = s.optJSONObject("attributes");
            }
            t.name = t.attrs.optString("friendly_name", t.id);
            things.put(t.id, t);
        }
        places(context, things);
        final List<Thing> list = exposed(context, things);
        sThings = list;
        sAt = System.currentTimeMillis();
        sFor = key;
        return list;
    }

    /** Each thing's area and floor, from the template; without them where it fails. */
    private static void places(Context context, Map<String, Thing> things) {
        for (String template : new String[] {TEMPLATE, TEMPLATE_NO_FLOORS}) {
            try {
                final JSONArray rows = new JSONArray(HomeAssistant.request(context, "POST",
                        "/api/template", new JSONObject().put("template", template)
                                .toString()).trim());
                for (int i = 0; i < rows.length(); i++) {
                    final JSONArray row = rows.optJSONArray(i);
                    final Thing t = row == null ? null : things.get(row.optString(0));
                    if (t != null) {
                        t.area = row.optString(1);
                        t.floor = row.optString(2);
                    }
                }
                return;
            } catch (IOException | JSONException e) {
                Log.i(TAG, "home places: " + e.getMessage());
            }
        }
    }

    /**
     * When Home Assistant's MCP server is there: only what is exposed to voice assistants,
     * with its aliases (and its areas, should the template have failed).
     */
    private static List<Thing> exposed(Context context, Map<String, Thing> things) {
        final List<Thing> all = new ArrayList<>(things.values());
        final long now = System.currentTimeMillis();
        if (!sMcp && now - sMcpCheckedAt < MCP_RETRY) {
            return all;
        }
        sMcpCheckedAt = now;
        final String text = liveContext(context);
        sMcp = text != null;
        if (text == null) {
            return all;
        }
        // Each exposed thing: the name it shows first, then its aliases; matched by name and
        // domain, as the live context leaves out entity ids.
        final Map<String, Thing> byName = new HashMap<>();
        for (Thing t : all) {
            byName.put(t.domain + "|" + plain(t.name), t);
        }
        final Set<Thing> shown = new LinkedHashSet<>();
        for (Map<String, String> entry : parseLiveContext(text)) {
            final String[] names = entry.getOrDefault("names", "").split(",");
            final Thing t = byName.get(entry.getOrDefault("domain", "") + "|"
                    + plain(names[0]));
            if (t == null) {
                continue;
            }
            t.aliases.clear();
            for (int i = 1; i < names.length; i++) {
                if (!names[i].trim().isEmpty()) {
                    t.aliases.add(names[i].trim());
                }
            }
            if (t.area.isEmpty() && entry.containsKey("areas")) {
                t.area = entry.get("areas").split(",")[0].trim();
            }
            shown.add(t);
        }
        // An empty live context more likely means something went wrong than nothing exposed.
        return shown.isEmpty() ? all : new ArrayList<>(shown);
    }

    /** The text of GetLiveContext, or null when Home Assistant has no MCP server for it. */
    private static String liveContext(Context context) {
        final Mcp.Server server = server(context);
        // "GetLiveContext", or "homeassistant__GetLiveContext" in newer versions.
        String name = null;
        try {
            for (Mcp.Tool t : Mcp.tools(server, 0)) {
                if (HomeAssistant.bare(t.name).equals("GetLiveContext")) {
                    name = t.name;
                }
            }
        } catch (IOException | JSONException e) {
            Log.i(TAG, "home mcp: " + e.getMessage());
        }
        if (name == null) {
            return null;
        }
        final String out = Mcp.run(new Mcp.Tool(server, name, name, new JSONObject(), false),
                "{}", 400_000);
        if (out.startsWith("error:")) {
            Log.i(TAG, "home mcp: " + out);
            return null;
        }
        try {
            final JSONObject o = new JSONObject(out);
            return o.optString("result", out);
        } catch (JSONException e) {
            return out;
        }
    }

    /** Home Assistant's MCP server for the voice assistant's tools, with the same token. */
    static Mcp.Server server(Context context) {
        final Mcp.Server s = new Mcp.Server();
        s.url = Net.base(Prefs.string(context, Prefs.HA_URL), null) + "/api/mcp/assist";
        s.key = Prefs.string(context, Prefs.HA_TOKEN);
        return s;
    }

    /**
     * The entries of the live context's YAML list: "- names: ..." starts one, indented
     * "key: value" lines (quotes taken off) follow; deeper ones (attributes) are skipped.
     */
    static List<Map<String, String>> parseLiveContext(String text) {
        final List<Map<String, String>> out = new ArrayList<>();
        Map<String, String> entry = null;
        for (String line : text.split("\n")) {
            final String trimmed = line.trim();
            if (line.startsWith("- ")) {
                entry = new HashMap<>();
                out.add(entry);
            } else if (entry == null || !line.startsWith("  ") || line.startsWith("   ")) {
                continue;
            }
            final int colon = trimmed.indexOf(':');
            if (colon < 0) {
                continue;
            }
            final String k = trimmed.replaceFirst("^- ", "").substring(0,
                    trimmed.replaceFirst("^- ", "").indexOf(':')).trim();
            String v = trimmed.substring(colon + 1).trim();
            if (v.length() >= 2 && (v.startsWith("'") && v.endsWith("'")
                    || v.startsWith("\"") && v.endsWith("\""))) {
                v = v.substring(1, v.length() - 1);
            }
            entry.put(k, v);
        }
        return out;
    }

    /** The floors there are (Home Assistant 2024.1 on), in the order first met. */
    static List<String> floors(Context context) throws IOException, JSONException {
        final Set<String> floors = new LinkedHashSet<>();
        for (Thing t : all(context)) {
            if (!t.floor.isEmpty()) {
                floors.add(t.floor);
            }
        }
        return new ArrayList<>(floors);
    }

    /** The areas there are, as Home Assistant names them, in the order first met. */
    static List<String> areas(Context context) throws IOException, JSONException {
        final Set<String> areas = new LinkedHashSet<>();
        for (Thing t : all(context)) {
            if (!t.area.isEmpty()) {
                areas.add(t.area);
            }
        }
        return new ArrayList<>(areas);
    }

    /**
     * The things that fit: of the domain (if one is given), in the area or on the floor (if
     * one is given), and with all the words in their id, name or aliases. An exact name or
     * alias wins over things that only contain the words ("Küche" is the light called
     * Küche, not also the radio in the kitchen).
     */
    static List<Thing> find(Context context, String domain, String words, String area)
            throws IOException, JSONException {
        final String d = domain == null ? "" : domain.trim().toLowerCase(Locale.ROOT);
        final StringBuilder said = new StringBuilder();
        for (String word : plain(words).split(" ")) {
            if (!word.isEmpty() && !FILLER.contains(word)) {
                said.append(said.length() == 0 ? "" : " ").append(word);
            }
        }
        final String w = said.toString();
        final String a = plain(area);
        final List<Thing> hits = new ArrayList<>();
        final List<Thing> exact = new ArrayList<>();
        for (Thing t : all(context)) {
            if (!d.isEmpty() && !t.domain.equals(d)) {
                continue;
            }
            if (!a.isEmpty() && !plain(t.area).equals(a) && !plain(t.floor).equals(a)) {
                continue;
            }
            final String hay = " " + t.words() + " " + plain(t.area) + " ";
            boolean all = true;
            for (String word : w.split(" ")) {
                if (!word.isEmpty() && !hay.contains(word) && !hay.contains(stem(word))) {
                    all = false;
                    break;
                }
            }
            if (!all) {
                continue;
            }
            hits.add(t);
            if (!w.isEmpty() && (plain(t.name).equals(w) || plainAliases(t).contains(w))) {
                exact.add(t);
            }
        }
        return exact.isEmpty() ? hits : exact;
    }

    /** Words a name said aloud comes with that no thing's name needs ("das große Licht"). */
    private static final Set<String> FILLER = new java.util.HashSet<>(Arrays.asList(
            "der", "die", "das", "den", "dem", "des", "mein", "meine", "meinen", "the", "my"));

    /** A word without its plural ending: "lights" finds "light", "lichter" "licht". */
    private static String stem(String word) {
        if (word.length() > 4 && (word.endsWith("er") || word.endsWith("en"))) {
            return word.substring(0, word.length() - 2);
        }
        if (word.length() > 3 && word.endsWith("s")) {
            return word.substring(0, word.length() - 1);
        }
        return word;
    }

    private static List<String> plainAliases(Thing t) {
        final List<String> out = new ArrayList<>();
        for (String a : t.aliases) {
            out.add(plain(a));
        }
        return out;
    }

    static Thing get(Context context, String id) throws IOException, JSONException {
        for (Thing t : all(context)) {
            if (t.id.equals(id)) {
                return t;
            }
        }
        return null;
    }
}
