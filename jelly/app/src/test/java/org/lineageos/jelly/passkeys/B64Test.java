package org.lineageos.jelly.passkeys;

import java.util.Random;

public final class B64Test {
    private B64Test() {
    }

    public static void main(String[] args) {
        T.eq("-_8", B64.url(new byte[]{(byte) 0xfb, (byte) 0xff}), "url alphabet, no padding");
        T.eq("", B64.url(new byte[0]), "empty");
        T.eq("Zg", B64.url("f".getBytes()), "one byte");
        T.eq("Zm8", B64.url("fo".getBytes()), "two bytes");
        T.eq("Zm9v", B64.url("foo".getBytes()), "three bytes");
        T.eq(new byte[]{(byte) 0xfb, (byte) 0xff}, B64.fromUrl("-_8"), "decode url alphabet");

        Random r = new Random(42);
        for (int len = 0; len <= 64; len++) {
            byte[] data = new byte[len];
            r.nextBytes(data);
            String s = B64.url(data);
            T.check(s.indexOf('=') < 0 && s.indexOf('+') < 0 && s.indexOf('/') < 0,
                    "no padding or std chars len=" + len);
            T.eq(data, B64.fromUrl(s), "round trip len=" + len);
        }

        expectBad("a+b");
        expectBad("a/b");
        expectBad("ab=");
        expectBad("a");
        expectBad("ab cd");
        expectBad(null);
        T.done();
    }

    private static void expectBad(String s) {
        try {
            B64.fromUrl(s);
            T.check(false, "fromUrl should throw for " + s);
        } catch (IllegalArgumentException e) {
            T.check(true, "threw for " + s);
        }
    }
}
