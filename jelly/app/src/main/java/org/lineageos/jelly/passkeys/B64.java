package org.lineageos.jelly.passkeys;

/** Base64url without padding (RFC 4648 section 5), plain Java. */
public final class B64 {
    private static final char[] ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray();
    private static final int[] REVERSE = new int[128];

    static {
        java.util.Arrays.fill(REVERSE, -1);
        for (int i = 0; i < ALPHABET.length; i++) {
            REVERSE[ALPHABET[i]] = i;
        }
    }

    private B64() {
    }

    public static String url(byte[] data) {
        StringBuilder sb = new StringBuilder((data.length * 4 + 2) / 3);
        int i = 0;
        for (; i + 3 <= data.length; i += 3) {
            int v = (data[i] & 0xff) << 16 | (data[i + 1] & 0xff) << 8 | (data[i + 2] & 0xff);
            sb.append(ALPHABET[v >> 18 & 63]).append(ALPHABET[v >> 12 & 63])
                    .append(ALPHABET[v >> 6 & 63]).append(ALPHABET[v & 63]);
        }
        int rest = data.length - i;
        if (rest == 1) {
            int v = (data[i] & 0xff) << 16;
            sb.append(ALPHABET[v >> 18 & 63]).append(ALPHABET[v >> 12 & 63]);
        } else if (rest == 2) {
            int v = (data[i] & 0xff) << 16 | (data[i + 1] & 0xff) << 8;
            sb.append(ALPHABET[v >> 18 & 63]).append(ALPHABET[v >> 12 & 63])
                    .append(ALPHABET[v >> 6 & 63]);
        }
        return sb.toString();
    }

    /** Strict: only Base64url characters, no padding, no whitespace. */
    public static byte[] fromUrl(String s) {
        if (s == null) {
            throw new IllegalArgumentException("null");
        }
        int n = s.length();
        if (n % 4 == 1) {
            throw new IllegalArgumentException("bad length");
        }
        int[] vals = new int[n];
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            int v = c < 128 ? REVERSE[c] : -1;
            if (v < 0) {
                throw new IllegalArgumentException("bad character at " + i);
            }
            vals[i] = v;
        }
        byte[] out = new byte[n * 3 / 4];
        int o = 0;
        int i = 0;
        for (; i + 4 <= n; i += 4) {
            int v = vals[i] << 18 | vals[i + 1] << 12 | vals[i + 2] << 6 | vals[i + 3];
            out[o++] = (byte) (v >> 16);
            out[o++] = (byte) (v >> 8);
            out[o++] = (byte) v;
        }
        int rest = n - i;
        if (rest == 2) {
            int v = vals[i] << 18 | vals[i + 1] << 12;
            out[o++] = (byte) (v >> 16);
        } else if (rest == 3) {
            int v = vals[i] << 18 | vals[i + 1] << 12 | vals[i + 2] << 6;
            out[o++] = (byte) (v >> 16);
            out[o++] = (byte) (v >> 8);
        }
        return out;
    }
}
