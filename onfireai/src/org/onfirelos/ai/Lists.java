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
import java.util.Locale;

/**
 * Lists: shopping, to do, packing or any other the user names. Items go on, get ticked off
 * and are cleared; several at once ("milk, eggs and bread"). Kept on the tablet, or in Home
 * Assistant where a to-do list there fits (see {@link HomeTodo}).
 */
final class Lists {

    private Lists() {
    }

    /** "Einkaufsliste", "shopping" and "Einkauf" are one list: the name, plain and small. */
    static String name(String list) {
        String n = list == null ? "" : list.trim().toLowerCase(Locale.ROOT);
        n = n.replaceAll("(?i)^(die |meine |my |the )", "").replaceAll("(?i)\\s*(liste|list)$", "");
        if (n.isEmpty() || n.matches("einkauf|einkaufs|einkaufen|shopping|groceries")) {
            return "einkauf";
        }
        if (n.matches("to ?do|to-do|aufgaben|erledigen|todo")) {
            return "todo";
        }
        return n;
    }

    /** The items as the model gives them: a list, or one text ("milk, eggs and bread"). */
    private static JSONArray items(JSONObject args) {
        final JSONArray given = args.optJSONArray("items");
        if (given != null) {
            return given;
        }
        final JSONArray split = new JSONArray();
        for (String part : args.optString("items").split("\\s*(,|;|\\bund\\b|\\band\\b)\\s*")) {
            if (!part.trim().isEmpty()) {
                split.put(part.trim());
            }
        }
        return split;
    }

    /** One item, wherever the list lives: its number as said, its key there, text, done. */
    private static final class Entry {
        final int number;
        final String key;
        final String text;
        final boolean done;

        Entry(int number, String key, String text, boolean done) {
            this.number = number;
            this.key = key;
            this.text = text;
            this.done = done;
        }
    }

    /**
     * Where a list lives: on the tablet, or in Home Assistant once linked to a to-do list
     * there (then only there: nothing is kept on the tablet beside it).
     */
    private static final class Source {
        final Context context;
        final String list;
        /** The Home Assistant to-do list, or null for the tablet's own. */
        final String entity;
        private List<HomeTodo.Item> mHome;

        Source(Context context, String list) throws IOException, JSONException {
            this.context = context;
            this.list = list;
            this.entity = HomeTodo.entity(context, list);
        }

        List<Entry> entries() throws IOException, JSONException {
            final List<Entry> out = new ArrayList<>();
            if (entity == null) {
                for (Store.Item i : Store.get(context).items(list)) {
                    out.add(new Entry((int) i.id, String.valueOf(i.id), i.text, i.done));
                }
                return out;
            }
            mHome = HomeTodo.items(context, entity);
            for (int i = 0; i < mHome.size(); i++) {
                final HomeTodo.Item h = mHome.get(i);
                out.add(new Entry(i + 1, h.uid, h.text, h.done));
            }
            return out;
        }

        void add(String text) throws IOException, JSONException {
            if (entity == null) {
                Store.get(context).addItem(list, text);
            } else {
                HomeTodo.add(context, entity, text);
            }
        }

        void tick(Entry e, boolean delete) throws IOException, JSONException {
            if (entity == null) {
                final long id = Long.parseLong(e.key);
                if (delete) {
                    Store.get(context).deleteItem(id);
                } else {
                    Store.get(context).setDone(id, true);
                }
                return;
            }
            final HomeTodo.Item item = new HomeTodo.Item(e.key, e.text, e.done);
            if (delete) {
                HomeTodo.delete(context, entity, item);
            } else {
                HomeTodo.done(context, entity, item);
            }
        }

        int clear(boolean doneOnly) throws IOException, JSONException {
            return entity == null ? Store.get(context).clearList(list, doneOnly)
                    : HomeTodo.clear(context, entity, !doneOnly);
        }
    }

    /** Home Assistant did not answer for a list kept there: said plainly, nothing kept aside. */
    private static Tools.Result unreachable(String list, Exception e) {
        return new Tools.Result("error: the " + list + " list is kept in Home Assistant, which"
                + " did not answer (" + e.getMessage() + "). Tell the user; do not keep the"
                + " items anywhere else", null);
    }

    static Tools.Result add(Context context, JSONObject args) {
        final String list = name(args.optString("list"));
        final JSONArray items = items(args);
        final List<String> texts = new ArrayList<>();
        for (int i = 0; items != null && i < items.length(); i++) {
            final String text = items.optString(i).trim();
            // A question is no thing to buy: "Was steht auf der Liste?" read as an item.
            if (text.endsWith("?") || text.toLowerCase(java.util.Locale.ROOT).matches(
                    "(was|wie|wer|welche\\w*|what|which|how|who)\\b.*")) {
                return new Tools.Result("error: \"" + text + "\" is a question, not an item;"
                        + " to read the list use show_list", null);
            }
            if (!text.isEmpty()) {
                texts.add(text);
            }
        }
        if (texts.isEmpty()) {
            return new Tools.Result("error: no items given", null);
        }
        final Source source;
        try {
            source = new Source(context, list);
            for (String text : texts) {
                source.add(text);
            }
        } catch (IOException | JSONException e) {
            return unreachable(list, e);
        }
        final int n = texts.size();
        final String where = source.entity == null ? "" : " (in Home Assistant)";
        // At the lock screen anyone may add to a list, but not see what is on it.
        if (Tools.locked(context)) {
            return new Tools.Result(n + " added to " + list + where,
                    context.getString(R.string.chip_list_added, n));
        }
        return new Tools.Result(n + " added to " + list + where + "; now:\n"
                + describe(source), context.getString(R.string.chip_list_added, n),
                card(source));
    }

    static Tools.Result show(Context context, JSONObject args) {
        final String given = args.optString("list");
        if (given.trim().isEmpty() && !args.has("list")) {
            final List<String[]> lists = Store.get(context).lists();
            final StringBuilder out = new StringBuilder();
            if (!lists.isEmpty()) {
                out.append("lists on the tablet (open items):\n");
                for (String[] l : lists) {
                    out.append(l[0]).append(" (").append(l[1]).append(")\n");
                }
            }
            if (HomeAssistant.configured(context)) {
                try {
                    final List<HomeTodo.TodoList> home = HomeTodo.lists(context);
                    if (!home.isEmpty()) {
                        out.append("lists in Home Assistant (open items):\n");
                        for (HomeTodo.TodoList l : home) {
                            out.append(l.name).append(l.open < 0 ? "" : " (" + l.open + ")")
                                    .append('\n');
                        }
                    }
                } catch (IOException | JSONException e) {
                    out.append("(Home Assistant's lists: no answer)\n");
                }
            }
            return new Tools.Result(out.length() == 0 ? "no lists yet" : out.toString(), null);
        }
        final String list = name(given);
        try {
            final Source source = new Source(context, list);
            return new Tools.Result(describe(source), context.getString(R.string.chip_list,
                    title(context, list)), card(source));
        } catch (IOException | JSONException e) {
            return unreachable(list, e);
        }
    }

    /** Ticks items off (or deletes them): by number, or by their words. */
    static Tools.Result check(Context context, JSONObject args) {
        final String list = name(args.optString("list"));
        final boolean delete = "delete".equals(args.optString("action"));
        final JSONArray which = items(args);
        int n = 0;
        final Source source;
        try {
            source = new Source(context, list);
            final List<Entry> all = source.entries();
            for (int i = 0; i < which.length(); i++) {
                final Entry item = match(all, which.optString(i).trim()
                        .toLowerCase(Locale.ROOT));
                if (item == null) {
                    continue;
                }
                all.remove(item);
                source.tick(item, delete);
                n++;
            }
        } catch (IOException | JSONException e) {
            return unreachable(list, e);
        }
        if (n == 0) {
            return new Tools.Result("error: none of those on " + list + "; show_list first", null);
        }
        return new Tools.Result(n + (delete ? " deleted" : " ticked off") + "; now:\n"
                + describe(source), context.getString(R.string.chip_list_checked, n),
                card(source));
    }

    /**
     * The one item meant: a number is its number; else the item of exactly these words, or
     * the only one containing them as whole words. Unsure means none ("milk" never takes
     * "chocolate milk" along with "milk").
     */
    private static Entry match(List<Entry> items, String w) {
        if (w.isEmpty()) {
            return null;
        }
        if (w.matches("\\d+")) {
            for (Entry item : items) {
                if (w.equals(String.valueOf(item.number))) {
                    return item;
                }
            }
            return null;
        }
        Entry only = null;
        for (Entry item : items) {
            final String text = item.text.toLowerCase(Locale.ROOT);
            if (text.equals(w)) {
                return item;
            }
            if ((" " + text + " ").contains(" " + w + " ")) {
                if (only != null) {
                    return null;
                }
                only = item;
            }
        }
        return only;
    }

    static Tools.Result clear(Context context, JSONObject args) {
        final String list = name(args.optString("list"));
        final boolean all = args.optBoolean("all", false);
        try {
            final int n = new Source(context, list).clear(!all);
            return new Tools.Result(n + " removed from " + list,
                    context.getString(R.string.chip_list_cleared, title(context, list)));
        } catch (IOException | JSONException e) {
            return unreachable(list, e);
        }
    }

    private static String describe(Source source) {
        final List<Entry> items;
        try {
            items = source.entries();
        } catch (IOException | JSONException e) {
            return source.list + ": (could not be read again: " + e.getMessage() + ")";
        }
        if (items.isEmpty()) {
            return source.list + " is empty";
        }
        final StringBuilder out = new StringBuilder(source.list).append(":\n");
        for (Entry i : items) {
            out.append('[').append(i.number).append("] ").append(i.done ? "(done) " : "")
                    .append(i.text).append('\n');
        }
        return out.toString();
    }

    /** "einkauf" as the user reads it: "Einkaufsliste" / "Shopping list". */
    static String title(Context context, String list) {
        if ("einkauf".equals(list)) {
            return context.getString(R.string.list_shopping);
        }
        if ("todo".equals(list)) {
            return context.getString(R.string.list_todo);
        }
        return Character.toUpperCase(list.charAt(0)) + list.substring(1);
    }

    private static JSONObject card(Source source) {
        try {
            final JSONArray rows = new JSONArray();
            for (Entry i : source.entries()) {
                rows.put(new JSONObject().put("text", i.text).put("done", i.done));
            }
            return new JSONObject().put("type", "checklist")
                    .put("title", title(source.context, source.list)).put("rows", rows);
        } catch (IOException | JSONException e) {
            return null;
        }
    }
}
