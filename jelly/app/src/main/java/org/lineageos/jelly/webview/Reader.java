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

package org.lineageos.jelly.webview;

import android.content.Context;
import android.content.res.Configuration;
import android.text.Html;
import android.text.TextUtils;
import android.webkit.WebView;

import org.json.JSONException;
import org.json.JSONObject;
import org.lineageos.jelly.R;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.function.Consumer;

/**
 * Reader view and the text for reading aloud, from Mozilla's Readability -
 * the library behind Firefox's reader view. The small "is this an article"
 * test runs once a page has loaded; the library itself (84 kB) only when the
 * reader or read-aloud button is used.
 */
public final class Reader {

    /** Marks the reader view's history entry; back returns to the page. */
    public static final String MARK = "#jelly-reader";

    public static final class Article {
        public String title;
        public String byline;
        public String html;
        public String text;
        public String lang;
        public String url;
    }

    private static String sReaderable;
    private static String sReadability;

    private Reader() {
    }

    private static String raw(Context c, int id) {
        try (InputStream in = c.getResources().openRawResource(id)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
            return out.toString("UTF-8");
        } catch (IOException e) {
            return "";
        }
    }

    public static boolean isReaderUrl(String url) {
        return url != null && url.endsWith(MARK);
    }

    /** Whether the page looks like an article; false on any doubt. */
    public static void check(Context c, WebView view, Consumer<Boolean> result) {
        if (sReaderable == null) {
            sReaderable = raw(c, R.raw.readability_readerable);
        }
        if (sReaderable.isEmpty() || isReaderUrl(view.getUrl())) {
            result.accept(false);
            return;
        }
        view.evaluateJavascript("(function(){try{" + sReaderable
                // Collapsed sections (mobile Wikipedia) count; what the page
                // itself hides does not.
                + "\n;return isProbablyReaderable(document,{visibilityChecker:function(n){"
                + "return !(n.style&&n.style.display=='none')&&!n.hasAttribute('hidden');}});"
                + "}catch(e){return false;}})()",
                value -> result.accept("true".equals(value)));
    }

    /** The article of the page, or null. */
    public static void extract(Context c, WebView view, Consumer<Article> result) {
        if (sReadability == null) {
            sReadability = raw(c, R.raw.readability);
        }
        final String url = view.getUrl();
        view.evaluateJavascript("(function(){try{" + sReadability
                + "\n;var a=new Readability(document.cloneNode(true)).parse();"
                + "if(!a)return null;return JSON.stringify({t:a.title||document.title,"
                + "b:a.byline||'',c:a.content||'',x:a.textContent||'',"
                + "l:document.documentElement.lang||''});}catch(e){return null;}})()",
                value -> {
                    Article a = null;
                    try {
                        if (value != null && !"null".equals(value)) {
                            // A JSON string holding the JSON object.
                            JSONObject o = new JSONObject(
                                    new org.json.JSONTokener(value).nextValue().toString());
                            a = new Article();
                            a.title = o.optString("t");
                            a.byline = o.optString("b");
                            a.html = o.optString("c");
                            a.text = o.optString("x").replaceAll("\\s+", " ").trim();
                            a.lang = o.optString("l");
                            a.url = url;
                            if (a.text.length() < 200) {
                                a = null;
                            }
                        }
                    } catch (JSONException | RuntimeException e) {
                        a = null;
                    }
                    result.accept(a);
                });
    }

    /** The article as a calm page of its own, in the browser's history. */
    public static void show(WebView view, Article a) {
        Context c = view.getContext();
        boolean dark = (c.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        String fg = dark ? "#e6e6e6" : "#1f1f1f";
        String bg = dark ? "#202020" : "#fbfaf7";
        String muted = dark ? "#a0a0a0" : "#6b6b6b";
        String link = dark ? "#a9c48a" : "#2e521d";
        String html = "<!DOCTYPE html><html lang=\"" + Html.escapeHtml(a.lang) + "\"><head>"
                + "<meta charset=\"utf-8\"><meta name=\"viewport\" "
                + "content=\"width=device-width,initial-scale=1\">"
                + "<title>" + Html.escapeHtml(a.title) + "</title><style>"
                + "html{background:" + bg + ";color-scheme:" + (dark ? "dark" : "light") + "}"
                + "body{max-width:42em;margin:0 auto;padding:24px 28px 64px;color:" + fg + ";"
                + "font:20px/1.65 'Noto Serif',Georgia,serif;word-wrap:break-word}"
                + "h1{font:600 1.6em/1.25 sans-serif;margin:.4em 0 .2em}"
                + ".by{color:" + muted + ";font:0.8em sans-serif;margin-bottom:1.6em}"
                + "a{color:" + link + "}img,video,figure{max-width:100%;height:auto}"
                + "figure{margin:1em 0}figcaption{color:" + muted + ";font-size:.8em}"
                + "pre,code{white-space:pre-wrap;font-size:.85em}"
                + "blockquote{margin:1em 0;padding-left:1em;border-left:3px solid " + muted + "}"
                + "table{border-collapse:collapse;display:block;overflow-x:auto}"
                + "</style></head><body><h1>" + Html.escapeHtml(a.title) + "</h1>"
                + (TextUtils.isEmpty(a.byline) ? ""
                        : "<div class=\"by\">" + Html.escapeHtml(a.byline) + "</div>")
                + a.html + "</body></html>";
        String base = a.url;
        int hash = base.indexOf('#');
        if (hash >= 0) {
            base = base.substring(0, hash);
        }
        view.loadDataWithBaseURL(base + MARK, html, "text/html", "UTF-8", base + MARK);
    }
}
