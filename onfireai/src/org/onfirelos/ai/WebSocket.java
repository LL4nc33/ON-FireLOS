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

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;

import javax.net.ssl.SSLSocketFactory;

/**
 * A small WebSocket client (RFC 6455) for Home Assistant's live connection: text frames
 * only, answers pings, no extensions. Android 9 has no client of its own.
 */
final class WebSocket implements Closeable {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final Socket mSocket;
    private final DataInputStream mIn;
    private final OutputStream mOut;

    /** Connects to ws:// or wss://; reads time out after readMs (SocketTimeoutException). */
    WebSocket(String address, int readMs) throws IOException {
        final URI uri = URI.create(address);
        final boolean secure = "wss".equalsIgnoreCase(uri.getScheme());
        final int port = uri.getPort() > 0 ? uri.getPort() : secure ? 443 : 80;
        final Socket plain = new Socket();
        plain.connect(new InetSocketAddress(uri.getHost(), port), 8000);
        mSocket = secure ? ((SSLSocketFactory) SSLSocketFactory.getDefault())
                .createSocket(plain, uri.getHost(), port, true) : plain;
        mSocket.setSoTimeout(15000);
        mIn = new DataInputStream(mSocket.getInputStream());
        mOut = mSocket.getOutputStream();
        final byte[] nonce = new byte[16];
        RANDOM.nextBytes(nonce);
        final String path = (uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/"
                : uri.getRawPath()) + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
        final String host = uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
        mOut.write(("GET " + path + " HTTP/1.1\r\nHost: " + host + "\r\nUpgrade: websocket\r\n"
                + "Connection: Upgrade\r\nSec-WebSocket-Key: "
                + Base64.getEncoder().encodeToString(nonce)
                + "\r\nSec-WebSocket-Version: 13\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        mOut.flush();
        final String status = line(mIn);
        if (!status.toLowerCase(Locale.ROOT).matches("http/1\\.[01] 101\\b.*")) {
            close();
            throw new IOException("websocket: " + status);
        }
        while (!line(mIn).isEmpty()) {
            // The headers; the server's accept key is not checked.
        }
        mSocket.setSoTimeout(readMs);
    }

    private static String line(InputStream in) throws IOException {
        final ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int c; (c = in.read()) != '\n'; ) {
            if (c < 0) {
                throw new IOException("websocket: closed in the handshake");
            }
            if (c != '\r') {
                b.write(c);
            }
        }
        return b.toString("US-ASCII");
    }

    synchronized void send(String text) throws IOException {
        frame(0x1, text.getBytes(StandardCharsets.UTF_8));
    }

    private synchronized void frame(int opcode, byte[] data) throws IOException {
        final ByteArrayOutputStream f = new ByteArrayOutputStream(data.length + 14);
        f.write(0x80 | opcode);
        if (data.length < 126) {
            f.write(0x80 | data.length);
        } else if (data.length < 65536) {
            f.write(0x80 | 126);
            f.write(data.length >> 8);
            f.write(data.length);
        } else {
            f.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) {
                f.write((int) ((long) data.length >> (8 * i)));
            }
        }
        final byte[] mask = new byte[4];
        RANDOM.nextBytes(mask);
        f.write(mask, 0, 4);
        for (int i = 0; i < data.length; i++) {
            f.write(data[i] ^ mask[i & 3]);
        }
        mOut.write(f.toByteArray());
        mOut.flush();
    }

    /** The next text message; pings are answered on the way. */
    String receive() throws IOException {
        final ByteArrayOutputStream message = new ByteArrayOutputStream();
        while (true) {
            final int b0 = mIn.readUnsignedByte();
            final int b1 = mIn.readUnsignedByte();
            final int opcode = b0 & 0x0f;
            long length = b1 & 0x7f;
            if (length == 126) {
                length = mIn.readUnsignedShort();
            } else if (length == 127) {
                length = mIn.readLong();
            }
            if (length > 16 * 1024 * 1024) {
                throw new IOException("websocket: message too large");
            }
            final byte[] mask = (b1 & 0x80) != 0 ? new byte[4] : null;
            if (mask != null) {
                mIn.readFully(mask);
            }
            final byte[] data = new byte[(int) length];
            mIn.readFully(data);
            if (mask != null) {
                for (int i = 0; i < data.length; i++) {
                    data[i] ^= mask[i & 3];
                }
            }
            if (opcode == 0x8) {
                throw new IOException("websocket: closed by the server");
            }
            if (opcode == 0x9) {
                frame(0xA, data);
                continue;
            }
            if (opcode == 0xA) {
                continue;
            }
            message.write(data, 0, data.length);
            if ((b0 & 0x80) != 0) {
                return message.toString("UTF-8");
            }
        }
    }

    static boolean timedOut(IOException e) {
        return e instanceof SocketTimeoutException;
    }

    @Override
    public void close() {
        try {
            mSocket.close();
        } catch (IOException ignored) {
            // Closed already.
        }
    }
}
