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

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Home Assistant, straight through its REST API with a long-lived token: what the house is
 * like (lights, windows, temperatures) and doing things in it. Doors, locks, alarm systems
 * and garage doors ask first, and not at the lock screen at all.
 */
final class HomeAssistant {

    /**
     * What may be switched without asking, also at the lock screen: light, sound, warmth,
     * air. Everything else (switches, scripts, scenes, locks, doors, alarms - a garage
     * opener is often just a switch) is asked first, and not done at the lock screen.
     */
    static final Set<String> FREE = new HashSet<>(Arrays.asList(
            "light", "media_player", "climate", "fan"));
    /** What may be looked at from the lock screen; not who is home, nor doors and locks. */
    private static final Set<String> FREE_TO_SEE = new HashSet<>(Arrays.asList(
            "light", "media_player", "climate", "fan", "sensor", "weather"));

    /** A call as Home Assistant will take it: its domain, service and the things it hits. */
    static final class Target {
        String domain = "";
        String service = "";
        /** The entity ids (one, several, or "all"); empty when the call names none. */
        final java.util.List<String> entities = new java.util.ArrayList<>();
        /** Hits whole areas or devices instead of named things. */
        boolean wide;
    }

    /** Reads a call the one way both the question and the call itself use. */
    static Target target(String arguments) {
        final Target t = new Target();
        try {
            final JSONObject a = new JSONObject(arguments);
            t.domain = a.optString("domain").trim().toLowerCase(Locale.ROOT);
            t.service = a.optString("service").trim().toLowerCase(Locale.ROOT);
            final JSONObject data = a.optJSONObject("data");
            final Object entity = data != null && data.has("entity_id")
                    ? data.opt("entity_id") : a.opt("entity_id");
            if (entity instanceof JSONArray) {
                for (int i = 0; i < ((JSONArray) entity).length(); i++) {
                    t.entities.add(((JSONArray) entity).optString(i).trim()
                            .toLowerCase(Locale.ROOT));
                }
            } else if (entity != null && entity != JSONObject.NULL) {
                for (String e : String.valueOf(entity).split(",")) {
                    if (!e.trim().isEmpty()) {
                        t.entities.add(e.trim().toLowerCase(Locale.ROOT));
                    }
                }
            }
            t.wide = t.entities.contains("all") || (data != null
                    && (data.has("area_id") || data.has("device_id")));
        } catch (JSONException e) {
            t.wide = true;
        }
        return t;
    }

    private HomeAssistant() {
    }

    static boolean configured(Context context) {
        return !Prefs.string(context, Prefs.HA_URL).isEmpty()
                && !Prefs.string(context, Prefs.HA_TOKEN).isEmpty();
    }

    private static String base(Context context) {
        return Net.base(Prefs.string(context, Prefs.HA_URL), null);
    }

    static String request(Context context, String method, String path, String body)
            throws IOException {
        final HttpURLConnection c = Net.open(base(context) + path, 5000, 15000, null);
        try {
            c.setRequestMethod(method);
            c.setRequestProperty("Authorization", "Bearer "
                    + Prefs.string(context, Prefs.HA_TOKEN));
            c.setRequestProperty("Content-Type", "application/json");
            if (body != null) {
                c.setDoOutput(true);
                try (OutputStream out = c.getOutputStream()) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            final int code = c.getResponseCode();
            if (code / 100 != 2) {
                throw new LlmClient.ServerException(String.valueOf(code));
            }
            return Net.readAll(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    /** A GET for bytes: a camera's picture (/api/camera_proxy/camera.x). */
    static byte[] bytes(Context context, String path) throws IOException {
        final HttpURLConnection c = Net.open(base(context) + path, 5000, 15000, null);
        try {
            c.setRequestProperty("Authorization", "Bearer "
                    + Prefs.string(context, Prefs.HA_TOKEN));
            final int code = c.getResponseCode();
            if (code / 100 != 2) {
                throw new LlmClient.ServerException(String.valueOf(code));
            }
            try (java.io.InputStream in = c.getInputStream()) {
                final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                final byte[] buf = new byte[16384];
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    if (out.size() > 8 * 1024 * 1024) {
                        throw new IOException("picture too large");
                    }
                }
                return out.toByteArray();
            }
        } finally {
            c.disconnect();
        }
    }

    /** For the settings: reachable, and how many things it knows. */
    static int count(Context context) throws IOException, JSONException {
        return new JSONArray(request(context, "GET", "/api/states", null)).length();
    }

    /**
     * The question before a guarded call, as one would ask it: "Haustür aufsperren?" - the
     * thing's own name from Home Assistant and the action in words.
     */
    static String question(Context context, String arguments) {
        final Target t = target(arguments);
        final String service = t.service;
        final StringBuilder names = new StringBuilder();
        for (String entity : t.entities) {
            String name = entity.contains(".") ? entity.substring(entity.indexOf('.') + 1)
                    .replace('_', ' ') : entity;
            try {
                final JSONObject state = new JSONObject(request(context, "GET",
                        "/api/states/" + android.net.Uri.encode(entity), null));
                final JSONObject attrs = state.optJSONObject("attributes");
                if (attrs != null && !attrs.optString("friendly_name").isEmpty()) {
                    name = attrs.optString("friendly_name");
                }
            } catch (IOException | JSONException ignored) {
            }
            names.append(names.length() == 0 ? "" : ", ").append(name);
        }
        if (t.wide || names.length() == 0) {
            names.append(names.length() == 0 ? "" : ", ").append(context.getString(
                    R.string.ha_everything));
        }
        final String name = names.toString();
        final int action;
        switch (service) {
            case "unlock": action = R.string.ha_unlock; break;
            case "lock": action = R.string.ha_lock; break;
            case "open_cover": action = R.string.ha_open; break;
            case "close_cover": action = R.string.ha_close; break;
            case "alarm_disarm": action = R.string.ha_disarm; break;
            case "turn_on": action = R.string.ha_on; break;
            case "turn_off": action = R.string.ha_off; break;
            case "toggle": action = R.string.ha_toggle; break;
            default:
                if (service.startsWith("alarm_arm")) {
                    action = R.string.ha_arm;
                } else {
                    return context.getString(R.string.confirm_home, name + ": "
                            + service.replace('_', ' '));
                }
        }
        return context.getString(action, name);
    }

    // ---------------------------------------------------------------- what is safe

    /** Covers that only shade: free like a light. Garage doors, gates and doors are not. */
    private static final Set<String> SHADES = new HashSet<>(Arrays.asList(
            "blind", "shade", "shutter", "curtain", "awning"));

    /**
     * Whether a resolved call may run without asking, also at the lock screen: light, sound,
     * warmth, air, the vacuum, and blinds; each named, nothing hidden in it.
     */
    static boolean free(Context context, String arguments) {
        final Target t = target(arguments);
        if (t.wide || t.entities.isEmpty()) {
            return false;
        }
        for (String e : t.entities) {
            if (!e.startsWith(t.domain + ".") || !freeThing(context, e)) {
                return false;
            }
        }
        return true;
    }

    private static boolean freeThing(Context context, String entity) {
        final String domain = entity.contains(".") ? entity.substring(0, entity.indexOf('.'))
                : "";
        if (FREE.contains(domain) || "vacuum".equals(domain)) {
            return true;
        }
        if (!"cover".equals(domain)) {
            return false;
        }
        try {
            final HomeIndex.Thing t = HomeIndex.get(context, entity);
            return t != null && SHADES.contains(t.deviceClass());
        } catch (IOException | JSONException e) {
            return false;
        }
    }

    // ---------------------------------------------------------------- tools

    /** What counts as "still on" for "was ist noch an?": on, open, running, unlocked. */
    private static boolean active(HomeIndex.Thing t) {
        switch (t.domain) {
            case "sensor": case "weather": case "scene": case "script": case "automation":
            case "sun": case "zone": case "person": case "device_tracker": case "update":
            case "button": case "event": case "number": case "select": case "input_number":
            case "input_select": case "input_text": case "input_datetime":
                return false;
            case "climate":
                return !"off".equals(t.state) && !"unavailable".equals(t.state);
            case "lock":
                return "unlocked".equals(t.state) || "open".equals(t.state)
                        || "unlocking".equals(t.state);
            case "media_player":
                return "playing".equals(t.state);
            case "vacuum":
                return "cleaning".equals(t.state) || "returning".equals(t.state);
            default:
                return "on".equals(t.state) || "open".equals(t.state)
                        || "opening".equals(t.state);
        }
    }

    /** One thing, as the model reads it: id, name, aliases, state and what matters of it. */
    private static void line(StringBuilder out, HomeIndex.Thing t) {
        out.append("  ").append(t.id).append(" \"").append(t.name).append('"');
        if (!t.aliases.isEmpty()) {
            out.append(" (also: ").append(android.text.TextUtils.join(", ", t.aliases))
                    .append(')');
        }
        out.append(": ").append(t.state);
        final JSONObject a = t.attrs;
        final String unit = a.optString("unit_of_measurement");
        if (!unit.isEmpty()) {
            out.append(' ').append(unit);
        }
        if (!a.optString("device_class").isEmpty() && !"sensor".equals(t.domain)) {
            out.append(" [").append(a.optString("device_class")).append(']');
        }
        if (a.has("brightness") && !a.isNull("brightness")) {
            out.append(", brightness ").append(Math.round(a.optDouble("brightness") * 100
                    / 255)).append('%');
        }
        if (a.has("current_temperature")) {
            out.append(", now ").append(a.opt("current_temperature"));
        }
        if (a.has("temperature") && "climate".equals(t.domain)) {
            out.append(", set to ").append(a.opt("temperature"));
        }
        if (a.has("current_position")) {
            out.append(", position ").append(a.opt("current_position")).append('%');
        }
        if (a.has("media_title")) {
            out.append(", \"").append(a.optString("media_title")).append('"');
        }
        out.append('\n');
    }

    /** One thing for the card (Cards.home): its state and what its control needs. */
    private static JSONObject cardThing(Context context, HomeIndex.Thing t, boolean stuck) {
        final JSONObject o = new JSONObject();
        try {
            final JSONObject a = t.attrs;
            o.put("id", t.id).put("name", t.name).put("area", t.area).put("domain", t.domain)
                    .put("state", t.state).put("free", freeThing(context, t.id))
                    .put("stuck", stuck);
            if (a.has("brightness") && !a.isNull("brightness")) {
                o.put("brightness", Math.round(a.optDouble("brightness") * 100 / 255));
            }
            final JSONArray modes = a.optJSONArray("supported_color_modes");
            boolean dims = false;
            for (int i = 0; modes != null && i < modes.length(); i++) {
                dims |= !"onoff".equals(modes.optString(i));
            }
            o.put("dims", dims);
            if (a.has("current_temperature") && !a.isNull("current_temperature")) {
                o.put("current", a.optDouble("current_temperature"));
            }
            if ("climate".equals(t.domain) && a.has("temperature")
                    && !a.isNull("temperature")) {
                o.put("target", a.optDouble("temperature"));
                o.put("min", a.optDouble("min_temp", 5));
                o.put("max", a.optDouble("max_temp", 30));
                o.put("step", a.optDouble("target_temp_step", 0.5));
            }
            if (a.has("current_position")) {
                o.put("position", a.optInt("current_position"));
            }
            if (!a.optString("media_title").isEmpty()) {
                o.put("title", a.optString("media_title"));
            }
        } catch (JSONException ignored) {
        }
        return o;
    }

    static Tools.Result states(Context context, JSONObject args) {
        if (!configured(context)) {
            return new Tools.Result("error: Home Assistant is not set up", null);
        }
        try {
            final boolean locked = Tools.locked(context);
            final boolean onlyActive = args.optBoolean("active", false);
            final List<HomeIndex.Thing> found = HomeIndex.find(context,
                    args.optString("domain"), args.optString("search"), args.optString("area"));
            // By area, the areas in the order Home Assistant has them; things without one last.
            final Map<String, StringBuilder> byArea = new LinkedHashMap<>();
            final Map<String, List<JSONObject>> cardByArea = new LinkedHashMap<>();
            int n = 0;
            for (HomeIndex.Thing t : found) {
                if (locked && !FREE_TO_SEE.contains(t.domain)) {
                    continue;
                }
                if (onlyActive && !active(t)) {
                    continue;
                }
                if (n++ >= 60) {
                    break;
                }
                final String area = t.area.isEmpty() ? "" : t.area;
                StringBuilder b = byArea.get(area);
                if (b == null) {
                    b = new StringBuilder();
                    byArea.put(area, b);
                }
                line(b, t);
                List<JSONObject> c = cardByArea.get(area);
                if (c == null) {
                    c = new ArrayList<>();
                    cardByArea.put(area, c);
                }
                c.add(cardThing(context, t, false));
            }
            final StringBuilder out = new StringBuilder();
            if (locked) {
                out.append("(the tablet is locked: only lights, media, heating, fans and"
                        + " sensors show; for anything else it must be unlocked first)\n");
            }
            for (Map.Entry<String, StringBuilder> e : byArea.entrySet()) {
                if (e.getKey().isEmpty()) {
                    continue;
                }
                out.append(e.getKey()).append(":\n").append(e.getValue());
            }
            if (byArea.containsKey("")) {
                out.append(byArea.size() > 1 ? "no area:\n" : "").append(byArea.get(""));
            }
            if (n == 0) {
                out.append(onlyActive ? "nothing of that is on or open" : "nothing matches");
                if (!args.optString("area").isEmpty()) {
                    out.append("; the areas are: ").append(android.text.TextUtils.join(", ",
                            HomeIndex.areas(context)));
                    final List<String> floors = HomeIndex.floors(context);
                    if (!floors.isEmpty()) {
                        out.append("; the floors (as area too): ").append(
                                android.text.TextUtils.join(", ", floors));
                    }
                }
            } else if (n > 60) {
                out.append("(more; narrow it down by domain or area)\n");
            }
            // A card to adjust by hand: up to 12 things, by area as the answer has them.
            JSONObject card = null;
            if (n > 0 && n <= 12) {
                final List<JSONObject> shown = new ArrayList<>();
                for (Map.Entry<String, List<JSONObject>> e : cardByArea.entrySet()) {
                    if (!e.getKey().isEmpty()) {
                        shown.addAll(e.getValue());
                    }
                }
                if (cardByArea.containsKey("")) {
                    shown.addAll(cardByArea.get(""));
                }
                card = Cards.homeCard(shown, onlyActive || n > 3);
            }
            return new Tools.Result(out.toString(), context.getString(R.string.chip_home),
                    card);
        } catch (IOException | JSONException e) {
            return new Tools.Result("error: Home Assistant: " + LlmClient.describe(context, e),
                    null);
        }
    }

    /**
     * A call as it will run: things named by name or area instead of entity ids are looked
     * up here, before anything is asked or done. Gives the call with its entity ids, or
     * "error: ..." for the model (nothing found, or several where one was meant).
     */
    static String resolve(Context context, String arguments) {
        try {
            final JSONObject a = new JSONObject(arguments == null || arguments.trim().isEmpty()
                    ? "{}" : arguments);
            final Target t = target(a.toString());
            if (!t.entities.isEmpty() || t.domain.isEmpty()) {
                return a.toString();
            }
            final String name = a.optString("name").trim();
            final String area = a.optString("area").trim();
            if (name.isEmpty() && area.isEmpty()) {
                return a.toString();
            }
            final List<HomeIndex.Thing> found = HomeIndex.find(context, t.domain, name, area);
            if (found.isEmpty()) {
                return "error: no " + t.domain + (name.isEmpty() ? "" : " called \"" + name
                        + "\"") + (area.isEmpty() ? "" : " in " + area) + "; home_state shows"
                        + " what there is. Do not switch another thing in its place: if none"
                        + " fits, tell the user it was not found (it may not be exposed to"
                        + " voice assistants in Home Assistant)";
            }
            // A name meant one thing: with several, ask which (an area alone means all there).
            if (!name.isEmpty() && found.size() > 1) {
                final StringBuilder b = new StringBuilder("error: several fit \"" + name
                        + "\": ");
                for (int i = 0; i < found.size() && i < 8; i++) {
                    final HomeIndex.Thing f = found.get(i);
                    b.append(i == 0 ? "" : ", ").append(f.name).append(f.area.isEmpty() ? ""
                            : " (" + f.area + ")").append(" = ").append(f.id);
                }
                return b.append(". Ask the user which one they mean; do not guess.")
                        .toString();
            }
            final JSONArray ids = new JSONArray();
            for (HomeIndex.Thing f : found) {
                ids.put(f.id);
            }
            a.put("entity_id", ids);
            a.remove("name");
            a.remove("area");
            return a.toString();
        } catch (IOException | JSONException e) {
            return "error: Home Assistant: " + LlmClient.describe(context, e);
        }
    }

    static Tools.Result call(Context context, JSONObject args) {
        if (!configured(context)) {
            return new Tools.Result("error: Home Assistant is not set up", null);
        }
        final String resolved = resolve(context, args.toString());
        if (resolved.startsWith("error:")) {
            return new Tools.Result(resolved, null);
        }
        final Target t = target(resolved);
        final String domain = t.domain;
        final String service = t.service;
        if (domain.isEmpty() || service.isEmpty()) {
            return new Tools.Result("error: domain and service are needed", null);
        }
        if (!domain.matches("[a-z0-9_]+") || !service.matches("[a-z0-9_]+")) {
            return new Tools.Result("error: no such service " + domain + "." + service, null);
        }
        if (!free(context, resolved) && Tools.locked(context)) {
            return new Tools.Result("error: the tablet is locked; at the lock screen only"
                    + " lights, media, heating, fans, the vacuum and blinds, each by its"
                    + " entity_id", null);
        }
        try {
            final JSONObject given = new JSONObject(resolved);
            final JSONObject data = given.optJSONObject("data") != null
                    ? given.optJSONObject("data") : new JSONObject();
            // The very things the question named, in the form it read them.
            if (!t.entities.isEmpty()) {
                data.put("entity_id", t.entities.size() == 1 ? t.entities.get(0)
                        : new JSONArray(t.entities));
            }
            final int delay = given.optInt("delay_minutes", 0);
            if (delay > 0) {
                HomeLater.schedule(context, domain, service, data, delay);
                return new Tools.Result("scheduled: " + domain + "." + service + " " + data
                        + " in " + delay + " min", context.getString(R.string.chip_home_later,
                        delay));
            }
            final Map<String, String> before = statesOf(context, t.entities);
            request(context, "POST", "/api/services/" + domain + "/" + service,
                    data.toString());
            HomeIndex.stale();
            final Set<String> stuck = new HashSet<>();
            final String checked = check(context, service, before, stuck);
            return new Tools.Result("done: " + domain + "." + service + " " + data + checked,
                    context.getString(R.string.chip_home_done), card(context, t.entities, stuck));
        } catch (IOException | JSONException e) {
            return new Tools.Result("error: Home Assistant: " + LlmClient.describe(context, e),
                    null);
        }
    }

    /** Runs a call kept for later (HomeLater), as it was confirmed then. */
    static void callNow(Context context, String domain, String service, String data)
            throws IOException {
        request(context, "POST", "/api/services/" + domain + "/" + service, data);
        HomeIndex.stale();
    }

    private static Map<String, String> statesOf(Context context, List<String> ids) {
        final Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < ids.size() && i < 6; i++) {
            try {
                out.put(ids.get(i), new JSONObject(request(context, "GET", "/api/states/"
                        + android.net.Uri.encode(ids.get(i)), null)).optString("state"));
            } catch (IOException | JSONException ignored) {
            }
        }
        return out;
    }

    /**
     * Looks again a moment later: Home Assistant says done once it has passed the call on,
     * not when the lamp is on. A thing that should have changed and did not is told, so the
     * answer is not "erledigt" for a light that stayed dark.
     */
    private static String check(Context context, String service,
            Map<String, String> before, Set<String> stuckOut) {
        if (before.isEmpty()) {
            return "";
        }
        try {
            // Also for a dimmer or the heating: their card should show the new state.
            Thread.sleep(CHANGES.contains(service) ? 1500 : 800);
        } catch (InterruptedException e) {
            return "";
        }
        if (!CHANGES.contains(service)) {
            return "";
        }
        final Map<String, String> after = statesOf(context, new ArrayList<>(before.keySet()));
        final StringBuilder out = new StringBuilder("\ncheck:");
        boolean stuck = false;
        for (Map.Entry<String, String> e : before.entrySet()) {
            final String now = after.get(e.getKey());
            out.append(' ').append(e.getKey()).append(" now ").append(now);
            if (now != null && now.equals(e.getValue()) && !now.equals(goal(service))) {
                out.append(" (DID NOT CHANGE)");
                stuck = true;
                stuckOut.add(e.getKey());
            }
            out.append(';');
        }
        if (stuck) {
            out.append(" Tell the user plainly that it did not react; it may be offline or"
                    + " unplugged.");
        }
        return out.toString();
    }

    /** The card after a switch: the things it hit, as they are now (up to 12). */
    static JSONObject card(Context context, List<String> ids, Set<String> stuck) {
        final List<JSONObject> things = new ArrayList<>();
        for (String id : ids) {
            if (things.size() >= 12) {
                break;
            }
            try {
                final HomeIndex.Thing t = HomeIndex.get(context, id);
                if (t != null) {
                    things.add(cardThing(context, t, stuck.contains(id)));
                }
            } catch (IOException | JSONException ignored) {
            }
        }
        return things.isEmpty() ? null : Cards.homeCard(things, things.size() > 3);
    }

    /** Services whose effect shows in the state. */
    private static final Set<String> CHANGES = new HashSet<>(Arrays.asList("turn_on",
            "turn_off", "toggle", "open_cover", "close_cover", "lock", "unlock"));

    /** The state a service leads to; a thing already there has not failed. */
    private static String goal(String service) {
        switch (service) {
            case "turn_on": return "on";
            case "turn_off": return "off";
            case "open_cover": return "open";
            case "close_cover": return "closed";
            case "lock": return "locked";
            case "unlock": return "unlocked";
            default: return "";
        }
    }

    // ---------------------------------------------------------------- MCP

    /** Whether an MCP server the user entered is a Home Assistant's. */
    static boolean isHomeMcp(String url) {
        return url != null && url.matches("(?i)^https?://[^/]+(/[^?]*)?/api/mcp(/[a-z_]+)?/?$");
    }

    /**
     * Home Assistant's full MCP server (/api/mcp) may, for an admin's token, reach things
     * never exposed to voice assistants; /api/mcp/assist keeps to the exposed ones.
     */
    static boolean isFullHomeMcp(String url) {
        return url != null && url.matches("(?i)^https?://[^/]+(/[^?]*)?/api/mcp/?$");
    }

    /** Its tools that only look, or only set light, sound, warmth, a timer or the list. */
    private static final Set<String> MCP_FREE = new HashSet<>(Arrays.asList(
            "GetLiveContext", "GetDateTime", "HassGetState", "HassGetWeather",
            "HassClimateGetTemperature", "HassGetCurrentTime", "HassGetCurrentDate",
            "HassLightSet", "HassClimateSetTemperature", "HassMediaPause", "HassMediaUnpause",
            "HassMediaNext", "HassMediaPrevious", "HassSetVolume", "HassSetVolumeRelative",
            "HassMediaPlayerMute", "HassMediaPlayerUnmute", "HassMediaSearchAndPlay",
            "HassVacuumStart", "HassVacuumReturnToBase", "HassFanSetSpeed",
            "HassListAddItem", "HassListCompleteItem", "todo_get_items", "HassStartTimer",
            "HassCancelTimer", "HassCancelAllTimers", "HassIncreaseTimer",
            "HassDecreaseTimer", "HassPauseTimer", "HassUnpauseTimer", "HassTimerStatus"));

    /**
     * The house rules for Home Assistant's own tools, instead of the MCP spec's "ask unless
     * marked harmless" (its tools carry no such marks): on and off for lights, heating and
     * the like at once; locks, doors, garage doors, alarms and whatever is not clear, asked.
     */
    static boolean mcpFree(Context context, String named, String arguments) {
        final String tool = bare(named);
        if (MCP_FREE.contains(tool)) {
            return true;
        }
        if (!tool.equals("HassTurnOn") && !tool.equals("HassTurnOff")
                && !tool.equals("HassToggle") && !tool.equals("HassSetPosition")) {
            return false;
        }
        try {
            final JSONObject a = new JSONObject(arguments == null || arguments.isEmpty() ? "{}"
                    : arguments);
            final List<String> domains = list(a.opt("domain"));
            final List<String> classes = list(a.opt("device_class"));
            if (!domains.isEmpty()) {
                boolean all = true;
                for (String d : domains) {
                    all &= FREE.contains(d) || "vacuum".equals(d) || ("cover".equals(d)
                            && !classes.isEmpty() && SHADES.containsAll(classes));
                }
                if (all) {
                    return true;
                }
            }
            // By name: what it is, if this tablet knows the house over REST too.
            final String name = a.optString("name");
            if (name.isEmpty() || !configured(context)) {
                return false;
            }
            final List<HomeIndex.Thing> found = HomeIndex.find(context,
                    domains.size() == 1 ? domains.get(0) : "", name, a.optString("area"));
            if (found.isEmpty()) {
                return false;
            }
            for (HomeIndex.Thing t : found) {
                if (!freeThing(context, t.id)) {
                    return false;
                }
            }
            return true;
        } catch (IOException | JSONException e) {
            return false;
        }
    }

    /** The question before one of its guarded tools: "Haustür aufsperren?" where clear. */
    static String mcpQuestion(Context context, String named, String arguments) {
        final String tool = bare(named);
        JSONObject a;
        try {
            a = new JSONObject(arguments == null || arguments.isEmpty() ? "{}" : arguments);
        } catch (JSONException e) {
            a = new JSONObject();
        }
        String name = a.optString("name");
        if (name.isEmpty()) {
            name = a.optString("area").isEmpty() ? context.getString(R.string.ha_everything)
                    : a.optString("area");
        }
        final List<String> domains = list(a.opt("domain"));
        final boolean lock = domains.contains("lock");
        final boolean cover = domains.contains("cover");
        switch (tool) {
            case "HassTurnOn":
                return context.getString(lock ? R.string.ha_lock : cover ? R.string.ha_open
                        : R.string.ha_on, name);
            case "HassTurnOff":
                return context.getString(lock ? R.string.ha_unlock : cover ? R.string.ha_close
                        : R.string.ha_off, name);
            case "HassToggle":
                return context.getString(R.string.ha_toggle, name);
            default:
                return context.getString(R.string.confirm_home, name + ": " + tool);
        }
    }

    /**
     * After one of its tools switched something: the things it says it hit, looked at again
     * over REST, so a lamp that stayed dark is told.
     */
    static String mcpCheck(Context context, String named, String result) {
        final String tool = bare(named);
        if (!configured(context) || !(tool.equals("HassTurnOn") || tool.equals("HassTurnOff")
                || tool.equals("HassToggle"))) {
            return "";
        }
        try {
            final JSONObject o = new JSONObject(result);
            final JSONArray success = o.optJSONObject("data") == null ? null
                    : o.optJSONObject("data").optJSONArray("success");
            final List<String> ids = new ArrayList<>();
            for (int i = 0; success != null && i < success.length(); i++) {
                final String id = success.optJSONObject(i) == null ? ""
                        : success.optJSONObject(i).optString("id");
                if (id.contains(".")) {
                    ids.add(id);
                }
            }
            if (ids.isEmpty()) {
                return "";
            }
            HomeIndex.stale();
            // The state before is gone already; what it should be now is known.
            final Map<String, String> wanted = new LinkedHashMap<>();
            for (String id : ids) {
                wanted.put(id, tool.equals("HassToggle") ? "" : id.startsWith("lock.")
                        ? (tool.equals("HassTurnOn") ? "locked" : "unlocked")
                        : id.startsWith("cover.") ? (tool.equals("HassTurnOn") ? "open"
                        : "closed") : tool.equals("HassTurnOn") ? "on" : "off");
            }
            Thread.sleep(1500);
            final Map<String, String> now = statesOf(context, ids);
            final StringBuilder out = new StringBuilder("\ncheck:");
            boolean stuck = false;
            for (Map.Entry<String, String> e : wanted.entrySet()) {
                final String s = now.get(e.getKey());
                out.append(' ').append(e.getKey()).append(" now ").append(s);
                if (s != null && !e.getValue().isEmpty() && !s.equals(e.getValue())
                        && !s.endsWith("ing")) {
                    out.append(" (DID NOT CHANGE)");
                    stuck = true;
                }
                out.append(';');
            }
            if (stuck) {
                out.append(" Tell the user plainly that it did not react; it may be offline"
                        + " or unplugged.");
            }
            return out.toString();
        } catch (JSONException | InterruptedException e) {
            return "";
        }
    }

    /** A tool's name without the namespace newer versions put in front ("intent__"). */
    static String bare(String tool) {
        return tool == null ? "" : tool.substring(tool.lastIndexOf("__") < 0 ? 0
                : tool.lastIndexOf("__") + 2);
    }

    private static List<String> list(Object o) {
        final List<String> out = new ArrayList<>();
        if (o instanceof JSONArray) {
            for (int i = 0; i < ((JSONArray) o).length(); i++) {
                out.add(((JSONArray) o).optString(i).trim().toLowerCase(Locale.ROOT));
            }
        } else if (o != null && o != JSONObject.NULL && !String.valueOf(o).trim().isEmpty()) {
            out.add(String.valueOf(o).trim().toLowerCase(Locale.ROOT));
        }
        return out;
    }
}
