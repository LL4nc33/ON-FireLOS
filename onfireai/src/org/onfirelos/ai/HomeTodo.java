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
import java.util.ArrayList;
import java.util.List;

/**
 * Home Assistant's to-do lists (todo.*, 2023.11 on; read through the REST API with
 * return_response, 2024.8 on) as ON-FireAI's lists. A list linked to one lives only there:
 * what is said goes there, what someone adds in Home Assistant's app is read from there.
 * The shopping and to-do lists find theirs by themselves (todo.shopping_list, or a name
 * like "Einkauf", "Shopping", "To-do", "Aufgaben"); any other by its name in Home Assistant.
 */
final class HomeTodo {

    private HomeTodo() {
    }

    /** A to-do list in Home Assistant: entity id, name, open items. */
    static final class TodoList {
        final String id;
        final String name;
        final int open;

        TodoList(String id, String name, int open) {
            this.id = id;
            this.name = name;
            this.open = open;
        }
    }

    private static List<TodoList> sLists;
    private static long sListsAt;

    /** Home Assistant's to-do lists, kept for 30s. */
    static synchronized List<TodoList> lists(Context context) throws IOException,
            JSONException {
        if (sLists != null && System.currentTimeMillis() - sListsAt < 30_000) {
            return sLists;
        }
        final JSONArray states = new JSONArray(HomeAssistant.request(context, "GET",
                "/api/states", null));
        final List<TodoList> out = new ArrayList<>();
        for (int i = 0; i < states.length(); i++) {
            final JSONObject s = states.getJSONObject(i);
            final String id = s.optString("entity_id");
            if (!id.startsWith("todo.")) {
                continue;
            }
            final JSONObject a = s.optJSONObject("attributes");
            int open;
            try {
                open = Integer.parseInt(s.optString("state"));
            } catch (NumberFormatException e) {
                open = -1;
            }
            out.add(new TodoList(id, a == null ? id : a.optString("friendly_name", id), open));
        }
        sLists = out;
        sListsAt = System.currentTimeMillis();
        return out;
    }

    static synchronized void stale() {
        sLists = null;
    }

    /**
     * The Home Assistant list behind one of ON-FireAI's ("einkauf", "todo", "baumarkt"), or
     * null: none, or Home Assistant not set up. The one found the first time is kept;
     * "-" in the settings means none.
     */
    static String entity(Context context, String list) throws IOException, JSONException {
        if (!HomeAssistant.configured(context)) {
            return null;
        }
        final String kept = Prefs.string(context, Prefs.HA_LIST + list);
        if ("-".equals(kept)) {
            return null;
        }
        if (!kept.isEmpty()) {
            return kept;
        }
        final String found = find(lists(context), list);
        if (found != null && ("einkauf".equals(list) || "todo".equals(list))) {
            Prefs.put(context, Prefs.HA_LIST + list, found);
            takeOver(context, list, found);
        }
        return found;
    }

    /** The list fitting one of ON-FireAI's names, or null. */
    static String find(List<TodoList> lists, String list) {
        for (TodoList l : lists) {
            final String name = Lists.name(l.name);
            final String id = Lists.name(l.id.substring(5).replace('_', ' '));
            if (name.equals(list) || id.equals(list)) {
                return l.id;
            }
        }
        if ("einkauf".equals(list)) {
            for (TodoList l : lists) {
                if (l.id.equals("todo.shopping_list") || HomeIndex.plain(l.name + " " + l.id)
                        .matches(".*\\b(einkauf\\w*|shopping|groceries|grocery)\\b.*")) {
                    return l.id;
                }
            }
        }
        if ("todo".equals(list)) {
            for (TodoList l : lists) {
                if (HomeIndex.plain(l.name + " " + l.id.replace('_', ' '))
                        .matches(".*\\b(to ?do\\w*|aufgaben|tasks|erledigen)\\b.*")) {
                    return l.id;
                }
            }
        }
        return null;
    }

    /** Once, on linking: what was open on the tablet's own list goes over, so none is lost. */
    private static void takeOver(Context context, String list, String entity) {
        final Store store = Store.get(context);
        try {
            for (Store.Item i : store.items(list)) {
                if (!i.done) {
                    add(context, entity, i.text);
                }
            }
            store.clearList(list, false);
        } catch (IOException | JSONException e) {
            android.util.Log.w(Prefs.TAG, "lists: take over " + list + ": " + e);
        }
    }

    /** An item there: its uid, text and whether it is done. */
    static final class Item {
        final String uid;
        final String text;
        final boolean done;

        Item(String uid, String text, boolean done) {
            this.uid = uid;
            this.text = text;
            this.done = done;
        }
    }

    static List<Item> items(Context context, String entity) throws IOException, JSONException {
        final String body = new JSONObject().put("entity_id", entity).toString();
        final String raw;
        try {
            raw = HomeAssistant.request(context, "POST",
                    "/api/services/todo/get_items?return_response", body);
        } catch (LlmClient.ServerException e) {
            // Home Assistant before 2024.8 does not answer services with data over REST.
            throw new IOException("Home Assistant " + e.getMessage()
                    + ": reading to-do lists needs Home Assistant 2024.8 or later");
        }
        final JSONObject response = new JSONObject(raw).optJSONObject("service_response");
        final JSONObject mine = response == null ? null : response.optJSONObject(entity);
        final JSONArray items = mine == null ? null : mine.optJSONArray("items");
        final List<Item> out = new ArrayList<>();
        for (int i = 0; items != null && i < items.length(); i++) {
            final JSONObject o = items.getJSONObject(i);
            out.add(new Item(o.optString("uid", o.optString("summary")), o.optString("summary"),
                    "completed".equals(o.optString("status"))));
        }
        return out;
    }

    private static void call(Context context, String service, JSONObject data)
            throws IOException {
        HomeAssistant.request(context, "POST", "/api/services/todo/" + service, data.toString());
        stale();
    }

    static void add(Context context, String entity, String text) throws IOException,
            JSONException {
        call(context, "add_item", new JSONObject().put("entity_id", entity).put("item", text));
    }

    static void done(Context context, String entity, Item item) throws IOException,
            JSONException {
        call(context, "update_item", new JSONObject().put("entity_id", entity)
                .put("item", item.uid).put("status", "completed"));
    }

    static void delete(Context context, String entity, Item item) throws IOException,
            JSONException {
        call(context, "remove_item", new JSONObject().put("entity_id", entity)
                .put("item", item.uid));
    }

    /** Clears the done items, or all; how many went. */
    static int clear(Context context, String entity, boolean all) throws IOException,
            JSONException {
        final List<Item> items = items(context, entity);
        final JSONArray gone = new JSONArray();
        for (Item i : items) {
            if (all || i.done) {
                gone.put(i.uid);
            }
        }
        if (gone.length() > 0) {
            call(context, "remove_item", new JSONObject().put("entity_id", entity)
                    .put("item", gone));
        }
        return gone.length();
    }
}
