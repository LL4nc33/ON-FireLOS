package org.lineageos.jelly.passkeys;

import java.security.GeneralSecurityException;
import java.util.Arrays;

/** Pure parts of the RSA step: input expansion and output hash. */
public final class RsaPrfTest {
    public static void main(String[] args) throws Exception {
        byte[] s = new byte[32];
        for (int i = 0; i < 32; i++) {
            s[i] = (byte) i;
        }
        byte[] sCopy = s.clone();

        // Known value, computed independently with Python hashlib
        byte[] want = hex("0004a6950a06d3e3308ad7d3606ef810eb124e3943404ca746a12c51c7bf7768"
                + "390f8d842ac9cb62349779a7537a78327d545aaeb33b2d42c7d1dc3680a4b236"
                + "28627e9db8ad47bfe76dbe653d03d2c0a35999ed28a5023924150d72508668d2"
                + "442f95db4b0a7de880458b19966f21918f9644106e8d2eb4aff23845703cd214"
                + "920c1c9b0bc4358902b823c7675320d59ded234f308b9dfa5f8d844d1978330c"
                + "669fa873071768cf46b419ad2867bb6312b759007caf966dff1f1e9950229960"
                + "2725fbe9f84015dbf3deed592b4af13de19dcafdaf729d58add39b4d6816a697"
                + "802b7390608b26e7e3394e8eb2ec91e1474d6d664728c40bd4b0350f0ed520c7");
        byte[] x = RsaPrf.input(s);
        T.eq(256, x.length, "input: 256 bytes");
        T.eq(0, (int) x[0], "input: leading zero (X < n)");
        T.eq(want, x, "input: known value for S = 00..1f");
        T.eq(sCopy, s, "input: S unchanged");
        T.eq(x, RsaPrf.input(s), "input: deterministic");

        byte[] s2 = s.clone();
        s2[31] ^= 1;
        T.check(!Arrays.equals(x, RsaPrf.input(s2)), "input: different S, different X");

        byte[] empty = RsaPrf.input(new byte[0]);
        T.eq(hex("00b40711a88c7039756fb8a73827eabe2c0fe5a0346ca7e0a104adc0fc764f52"),
                Arrays.copyOfRange(empty, 0, 32), "input: empty S, start");
        T.eq(hex("3b17eb70034b5b71092521d184c5e7b069d47de657e51aef2be11a00c1150369"),
                Arrays.copyOfRange(empty, 224, 256), "input: empty S, end");
        T.check(throwsGse(() -> RsaPrf.input(null)), "input: null rejected");

        // output = SHA-256(raw left-padded with zeros to 256 bytes), raw is zeroed
        byte[] raw = "abc".getBytes("US-ASCII");
        byte[] w = RsaPrf.output(raw);
        T.eq(hex("e01b1043bf16e2919fc21bf72d37e7818052fa1612e2b5cc48082a1f608aa402"), w,
                "output: SHA-256(00..00 | abc), padded to 256 bytes");
        T.eq(new byte[3], raw, "output: raw value zeroed");
        byte[] full = RsaPrf.input(s);
        byte[] fullCopy = full.clone();
        T.eq(sha256(fullCopy), RsaPrf.output(full), "output: 256 bytes hashed unchanged");
        T.check(throwsGse(() -> RsaPrf.output(new byte[257])), "output: more than 256 bytes rejected");
        T.check(throwsGse(() -> RsaPrf.output(null)), "output: null rejected");
        T.check(throwsGse(() -> RsaPrf.output(new byte[0])), "output: empty rejected");

        // chain: Y0 = S, Y_i = output(rsa(input(Y_{i-1}))), W = Y_rounds
        T.eq(8, RsaPrf.CHIP_ROUNDS, "chain: 8 chip rounds");
        final int[] calls = {0};
        final boolean[] leadingZero = {true};
        RsaPrf.RawRsa reverse = in -> {
            calls[0]++;
            leadingZero[0] &= in.length == 256 && in[0] == 0;
            byte[] r = new byte[in.length];
            for (int i = 0; i < in.length; i++) {
                r[i] = in[in.length - 1 - i];
            }
            return r;
        };
        T.eq(hex("2db73c3d82fbcfa911221699c1169b08aada77c5cd0bf2e74f438727171c33db"),
                RsaPrf.chain(s, 8, reverse), "chain: known value, 8 rounds (Python)");
        T.eq(8, calls[0], "chain: 8 RSA calls");
        T.check(leadingZero[0], "chain: every input 256 bytes with leading zero");
        T.eq(hex("dde4478d8687df0a230081b8443f7b5246208bf562d19fb091f0a286e5fb61d4"),
                RsaPrf.chain(s, 1, reverse), "chain: 1 round");
        T.eq(sCopy, s, "chain: S unchanged");
        RsaPrf.RawRsa shortRsa = in -> {
            byte[] r = reverse.apply(in);
            return Arrays.copyOfRange(r, 1, r.length);
        };
        T.eq(hex("da582f5f44361486c1cc960b7f34300c3d4b221793c0dfc8f4c4d25e389846da"),
                RsaPrf.chain(s, 8, shortRsa), "chain: short RSA output padded");
        T.check(throwsGse(() -> RsaPrf.chain(s, 0, reverse)), "chain: 0 rounds rejected");
        T.check(throwsGse(() -> RsaPrf.chain(null, 8, reverse)), "chain: null rejected");
        T.check(throwsGse(() -> RsaPrf.chain(s, 8, in -> new byte[300])),
                "chain: too long RSA output rejected");

        T.done();
    }

    interface Call {
        void run() throws Exception;
    }

    private static boolean throwsGse(Call c) {
        try {
            c.run();
            return false;
        } catch (GeneralSecurityException e) {
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static byte[] sha256(byte[] b) throws Exception {
        return java.security.MessageDigest.getInstance("SHA-256").digest(b);
    }

    private static byte[] hex(String h) {
        byte[] b = new byte[h.length() / 2];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) Integer.parseInt(h.substring(2 * i, 2 * i + 2), 16);
        }
        return b;
    }
}
