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
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.SystemClock;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * The network: waiting out a Wi-Fi that drops for a few seconds instead of failing at once,
 * and the requests every part makes the same way.
 */
final class Net {

    /** How long a Wi-Fi reconnect takes on this tablet: 3 to 5 s, measured. */
    static final long RECONNECT_MS = 8000;

    /** The User-Agent of ON-FireAI's own requests. */
    static final String AGENT = "ON-FireAI";

    /** Text that large is not an answer to anything asked. */
    private static final int MAX_TEXT = 4 * 1024 * 1024;

    /** One way of fetching an address's text, handed to whoever builds the address. */
    interface Fetch {
        String get(String address) throws IOException;
    }

    private Net() {
    }

    static boolean connected(Context context) {
        final ConnectivityManager cm = (ConnectivityManager)
                context.getSystemService(Context.CONNECTIVITY_SERVICE);
        final NetworkInfo info = cm == null ? null : cm.getActiveNetworkInfo();
        return info != null && info.isConnected();
    }

    /**
     * Waits until the tablet has a network again, at most {@code maxMs}. A short pause even
     * when it seems connected: the connection that just failed may be on its way down.
     */
    static void await(Context context, long maxMs) {
        SystemClock.sleep(400);
        final long end = SystemClock.elapsedRealtime() + maxMs;
        boolean waited = false;
        while (!connected(context) && SystemClock.elapsedRealtime() < end) {
            waited = true;
            SystemClock.sleep(250);
        }
        if (waited) {
            Log.i(TAG, "network back: " + connected(context));
            // The address and routes come a moment after "connected".
            SystemClock.sleep(300);
        }
    }

    /** "server", "server/" and "https://server" as "https://server" (scheme null: none added). */
    static String base(String url, String scheme) {
        String b = url.trim();
        if (scheme != null && !b.contains("://")) {
            b = scheme + "://" + b;
        }
        while (b.endsWith("/")) {
            b = b.substring(0, b.length() - 1);
        }
        return b;
    }

    /** The network was not there (yet). */
    static boolean unreachable(Throwable e) {
        return e instanceof java.net.ConnectException
                || e instanceof java.net.NoRouteToHostException
                || e instanceof java.net.UnknownHostException;
    }

    /** The connection itself failed (worth one more try); a slow answer is not. */
    static boolean connectFailed(IOException e) {
        return e instanceof java.net.ConnectException
                || (e instanceof java.net.SocketTimeoutException
                        && String.valueOf(e.getMessage()).contains("connect"));
    }

    /** A connection with its timeouts and, unless null, a User-Agent; nothing sent yet. */
    static HttpURLConnection open(String address, int connectMs, int readMs, String agent)
            throws IOException {
        final HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(connectMs);
        c.setReadTimeout(readMs);
        if (agent != null) {
            c.setRequestProperty("User-Agent", agent);
        }
        return c;
    }

    /** A GET's text (at most 4 MB); any answer but 200 is an error. */
    static String get(String address, int connectMs, int readMs, String agent)
            throws IOException {
        final HttpURLConnection c = open(address, connectMs, readMs, agent);
        try {
            final int code = c.getResponseCode();
            if (code != 200) {
                throw new IOException("HTTP " + code);
            }
            return readAll(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    /**
     * Sends {@code body} as a JSON POST, with a bearer token unless it is null or empty
     * (other headers are set before). Returns the HTTP status.
     */
    static int postJson(HttpURLConnection c, String body, String bearer) throws IOException {
        c.setDoOutput(true);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", "application/json");
        if (bearer != null && !bearer.isEmpty()) {
            c.setRequestProperty("Authorization", "Bearer " + bearer);
        }
        try (OutputStream out = c.getOutputStream()) {
            out.write(body.getBytes(StandardCharsets.UTF_8));
        }
        return c.getResponseCode();
    }

    /** A whole stream as UTF-8 text; more than 4 MB is an error. */
    static String readAll(InputStream in) throws IOException {
        return new String(readAllBytes(in, MAX_TEXT, "too large"), StandardCharsets.UTF_8);
    }

    /** A whole stream; more than {@code max} bytes is an error saying {@code tooLarge}. */
    static byte[] readAllBytes(InputStream in, int max, String tooLarge) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 16);
        final byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) > 0) {
            out.write(buffer, 0, n);
            if (out.size() > max) {
                throw new IOException(tooLarge);
            }
        }
        return out.toByteArray();
    }

    /** The start of a stream: reading stops once {@code max} bytes (or a little more) are in. */
    static byte[] readBytes(InputStream in, int max) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] buffer = new byte[16384];
        for (int n; out.size() < max && (n = in.read(buffer)) > 0; ) {
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    /** The start of a stream as UTF-8 text, as {@link #readBytes}. */
    static String readString(InputStream in, int max) throws IOException {
        return new String(readBytes(in, max), StandardCharsets.UTF_8);
    }
}
