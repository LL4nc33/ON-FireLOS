package org.lineageos.jelly.passkeys;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;

/**
 * Minimal CBOR writer (RFC 8949): canonical (shortest) lengths, map keys
 * in the order in which they are written. Plain Java.
 */
public final class Cbor {
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    public Cbor() {
    }

    /** Starts a map with n entries; 2*n elements follow (key, value). */
    public static Cbor map(int n) {
        Cbor c = new Cbor();
        c.head(5, n);
        return c;
    }

    public Cbor text(String s) {
        byte[] b = s.getBytes(UTF8);
        head(3, b.length);
        out.write(b, 0, b.length);
        return this;
    }

    public Cbor bytes(byte[] b) {
        head(2, b.length);
        out.write(b, 0, b.length);
        return this;
    }

    public Cbor integer(long v) {
        if (v >= 0) {
            head(0, v);
        } else {
            head(1, -1 - v);
        }
        return this;
    }

    /** Appends already encoded CBOR (e.g. a nested map). */
    public Cbor raw(byte[] encoded) {
        out.write(encoded, 0, encoded.length);
        return this;
    }

    public byte[] toByteArray() {
        return out.toByteArray();
    }

    private void head(int major, long v) {
        int m = major << 5;
        if (v < 24) {
            out.write(m | (int) v);
        } else if (v < 0x100L) {
            out.write(m | 24);
            out.write((int) v);
        } else if (v < 0x10000L) {
            out.write(m | 25);
            out.write((int) (v >> 8));
            out.write((int) v);
        } else if (v < 0x100000000L) {
            out.write(m | 26);
            for (int s = 24; s >= 0; s -= 8) {
                out.write((int) (v >> s));
            }
        } else {
            out.write(m | 27);
            for (int s = 56; s >= 0; s -= 8) {
                out.write((int) (v >> s));
            }
        }
    }
}
