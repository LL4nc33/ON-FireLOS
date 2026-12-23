package org.lineageos.jelly.passkeys;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class VaultTest {
    private VaultTest() {
    }

    /** Stand-in for the Keystore HMAC: HmacSHA256 with a fixed key. */
    private static TeeMac fakeTee(final byte fill) {
        final byte[] key = new byte[32];
        Arrays.fill(key, fill);
        return new TeeMac() {
            @Override
            public byte[] mac(byte[] data) throws GeneralSecurityException {
                Mac m = Mac.getInstance("HmacSHA256");
                m.init(new SecretKeySpec(key, "HmacSHA256"));
                return m.doFinal(data);
            }
        };
    }

    private interface Body {
        void run() throws Exception;
    }

    private static void expect(Class<? extends Throwable> type, Body body, String msg) {
        try {
            body.run();
        } catch (Throwable e) {
            T.check(type.isInstance(e), msg + " (got " + e + ")");
            return;
        }
        T.check(false, msg + " (no exception)");
    }

    private static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    public static void main(String[] args) throws Exception {
        final TeeMac tee = fakeTee((byte) 0x11);
        final TeeMac otherTee = fakeTee((byte) 0x22);
        final char[] pass = "richtig-passwort".toCharArray();
        final char[] wrong = "falsches-passwort".toCharArray();
        final byte[] msg = "geheimer Schluessel".getBytes(StandardCharsets.UTF_8);

        // PBKDF2-HMAC-SHA256, RFC 7914 section 11: P="passwd", S="salt", c=1 (first 32 bytes).
        T.eq(hex("55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc"),
                Vault.pbkdf2("passwd".toCharArray(), "salt".getBytes(StandardCharsets.US_ASCII), 1),
                "pbkdf2 test vector");

        // Create, seal, open.
        final Vault.Unlocked u = Vault.create(pass, 1000, tee);
        T.eq("richtig-passwort", new String(pass), "caller's passphrase left intact");
        final byte[] sealed = u.seal(msg);
        T.eq(msg, u.open(sealed), "seal/open round trip");
        T.check(!Arrays.equals(sealed, u.seal(msg)), "fresh nonce per record");
        T.eq(new byte[0], u.open(u.seal(new byte[0])), "empty record");
        T.check(sealed.length == 12 + msg.length + 16, "record = nonce + ct + tag");
        final byte[] tampered = sealed.clone();
        tampered[tampered.length - 1] ^= 1;
        expect(GeneralSecurityException.class, () -> u.open(tampered), "tampered record rejected");
        expect(GeneralSecurityException.class, () -> u.open(new byte[5]), "short record rejected");

        // Header: version 1, salt 16 bytes, iterations.
        Vault.Header h = u.header();
        T.eq(1000, h.iterations(), "iterations stored");
        T.eq(16, h.salt().length, "salt 16 bytes");
        T.eq(12, h.nonce().length, "nonce 12 bytes");
        T.eq(48, h.wrappedKey().length, "wrapped DK = 32 + tag");
        byte[] enc = h.encode();
        T.eq(1, (int) enc[0], "format version 1 first");
        Vault.Header h2 = Vault.Header.decode(enc);
        T.eq(enc, h2.encode(), "header encode/decode round trip");
        T.eq(h.salt(), h2.salt(), "salt survives");
        T.eq(h.nonce(), h2.nonce(), "nonce survives");
        T.eq(h.wrappedKey(), h2.wrappedKey(), "wrapped DK survives");
        T.eq(h.iterations(), h2.iterations(), "iterations survive");
        h2.salt()[0] ^= 1;
        T.eq(h.salt(), h2.salt(), "accessors return copies");

        // Unlock with the right passphrase from the decoded header.
        Vault.Unlocked u2 = Vault.unlock(h2, pass, tee);
        T.eq(msg, u2.open(sealed), "unlock with decoded header opens old record");
        u2.close();

        // Wrong passphrase, different TEE key.
        final Vault.Header fh = h2;
        expect(Vault.BadPassphraseException.class, () -> Vault.unlock(fh, wrong, tee),
                "wrong passphrase");
        expect(Vault.BadPassphraseException.class, () -> Vault.unlock(fh, pass, otherTee),
                "other TEE key with right passphrase fails");

        // Tampered header: every field is bound.
        for (int i = 1; i < enc.length; i++) {
            final byte[] bad = enc.clone();
            bad[i] ^= 1;
            final int at = i;
            int it = ((bad[17] & 0xff) << 24) | ((bad[18] & 0xff) << 16)
                    | ((bad[19] & 0xff) << 8) | (bad[20] & 0xff);
            if (it < 1 || it > Vault.MAX_CALIBRATED_ITERATIONS) {
                // e.g. byte 17: 1000 -> 16 778 216 rounds, above the upper limit.
                expect(IllegalArgumentException.class, () -> Vault.Header.decode(bad),
                        "out-of-range iterations rejected at byte " + at);
                continue;
            }
            expect(Vault.BadPassphraseException.class,
                    () -> Vault.unlock(Vault.Header.decode(bad), pass, tee),
                    "tampered header byte " + at);
        }

        final byte[] negIt = enc.clone();
        negIt[17] = (byte) 0x80;
        expect(IllegalArgumentException.class, () -> Vault.Header.decode(negIt),
                "negative iterations rejected");
        final byte[] zeroIt = enc.clone();
        zeroIt[17] = zeroIt[18] = zeroIt[19] = zeroIt[20] = 0;
        expect(IllegalArgumentException.class, () -> Vault.Header.decode(zeroIt),
                "zero iterations rejected");

        // Upper limit: more than MAX_CALIBRATED_ITERATIONS is rejected (otherwise hours of PBKDF2).
        final byte[] hugeIt = enc.clone();
        hugeIt[17] = 0x40; // 2^30 + 1000
        expect(IllegalArgumentException.class, () -> Vault.Header.decode(hugeIt),
                "2^30 iterations rejected");
        final int cap = Vault.MAX_CALIBRATED_ITERATIONS;
        final byte[] overCap = enc.clone();
        overCap[17] = (byte) ((cap + 1) >>> 24);
        overCap[18] = (byte) ((cap + 1) >>> 16);
        overCap[19] = (byte) ((cap + 1) >>> 8);
        overCap[20] = (byte) (cap + 1);
        expect(IllegalArgumentException.class, () -> Vault.Header.decode(overCap),
                "cap + 1 iterations rejected");
        final byte[] atCap = enc.clone();
        atCap[17] = (byte) (cap >>> 24);
        atCap[18] = (byte) (cap >>> 16);
        atCap[19] = (byte) (cap >>> 8);
        atCap[20] = (byte) cap;
        T.eq(cap, Vault.Header.decode(atCap).iterations(), "cap itself accepted by decode");
        expect(IllegalArgumentException.class, () -> Vault.create(pass, cap + 1, tee),
                "create above cap");

        // Wrong version and any shortening or lengthening -> exception.
        final byte[] v2 = enc.clone();
        v2[0] = 2;
        expect(IllegalArgumentException.class, () -> Vault.Header.decode(v2), "version 2 rejected");
        final byte[] v0 = enc.clone();
        v0[0] = 0;
        expect(IllegalArgumentException.class, () -> Vault.Header.decode(v0), "version 0 rejected");
        for (int len = 0; len < enc.length; len++) {
            final byte[] cut = Arrays.copyOf(enc, len);
            expect(IllegalArgumentException.class, () -> Vault.Header.decode(cut),
                    "truncated to " + len);
        }
        final byte[] longer = Arrays.copyOf(enc, enc.length + 1);
        expect(IllegalArgumentException.class, () -> Vault.Header.decode(longer), "trailing byte");
        expect(IllegalArgumentException.class, () -> Vault.Header.decode(null), "null header");

        // New passphrase: old data stays readable, only with the new passphrase.
        final char[] newPass = "neues-passwort-123".toCharArray();
        final Vault.Header nh = u.rewrap(newPass, 1000, tee);
        T.eq(nh.encode(), u.header().encode(), "header() reflects rewrap");
        T.check(!Arrays.equals(nh.salt(), h.salt()), "rewrap uses a fresh salt");
        Vault.Unlocked u3 = Vault.unlock(Vault.Header.decode(nh.encode()), newPass, tee);
        T.eq(msg, u3.open(sealed), "old record readable with new passphrase");
        u3.close();
        expect(Vault.BadPassphraseException.class, () -> Vault.unlock(nh, pass, tee),
                "old passphrase no longer works");
        T.eq(msg, u.open(sealed), "unlocked vault still works after rewrap");

        // Iterations < 1 rejected.
        expect(IllegalArgumentException.class, () -> Vault.create(pass, 0, tee), "0 iterations");
        expect(IllegalArgumentException.class, () -> u.rewrap(newPass, -1, tee), "-1 iterations");

        // TEE returns wrong length -> error, but not "wrong passphrase".
        final TeeMac shortTee = new TeeMac() {
            @Override
            public byte[] mac(byte[] data) {
                return new byte[16];
            }
        };
        expect(GeneralSecurityException.class, () -> Vault.create(pass, 1000, shortTee),
                "short TEE output rejected");
        try {
            Vault.unlock(nh, newPass, shortTee);
            T.check(false, "short TEE output on unlock");
        } catch (Vault.BadPassphraseException e) {
            T.check(false, "TEE failure must not look like a wrong passphrase");
        } catch (GeneralSecurityException e) {
            T.check(true, "TEE failure surfaces as GeneralSecurityException");
        }

        // close() wipes DK; afterwards no more seal/open.
        u.close();
        expect(IllegalStateException.class, () -> u.seal(msg), "seal after close");
        expect(IllegalStateException.class, () -> u.open(sealed), "open after close");
        expect(IllegalStateException.class, () -> u.rewrap(newPass, 1000, tee), "rewrap after close");
        u.close(); // closing twice is allowed

        // try-with-resources
        try (Vault.Unlocked u4 = Vault.unlock(nh, newPass, tee)) {
            T.eq(msg, u4.open(sealed), "try-with-resources unlock");
        }

        // Unicode NFC: "Ä" precomposed and as A + diaeresis open the same vault.
        final char[] composed = "Bär-Öl-Straße-1".toCharArray();
        final char[] decomposed = "Bär-Öl-Straße-1".toCharArray();
        T.check(!Arrays.equals(composed, decomposed), "test strings really differ");
        try (Vault.Unlocked c1 = Vault.create(composed, 1000, tee)) {
            try (Vault.Unlocked c2 = Vault.unlock(c1.header(), decomposed, tee)) {
                T.check(c2 != null, "decomposed passphrase opens an NFC vault");
            }
            T.eq("Bär-Öl-Straße-1", new String(decomposed),
                    "caller's decomposed passphrase left intact");
        }
        try (Vault.Unlocked c3 = Vault.create(decomposed, 1000, tee)) {
            Vault.unlock(c3.header(), composed, tee).close();
            T.check(true, "composed passphrase opens a vault made with the decomposed one");
        }
        T.eq(Vault.pbkdf2(composed, new byte[16], 1), Vault.pbkdf2(decomposed, new byte[16], 1),
                "pbkdf2 sees NFC");

        // Additional data (AAD): a blob opens only with the same additional data.
        try (Vault.Unlocked a = Vault.create(pass, 1000, tee)) {
            final byte[] aad1 = {'J', 'P', 'K', 'S', 2};
            final byte[] aad2 = {'J', 'P', 'K', 'S', 3};
            final byte[] withAad = a.seal(msg, aad1);
            T.eq(msg, a.open(withAad, aad1.clone()), "same AAD opens");
            expect(GeneralSecurityException.class, () -> a.open(withAad, aad2), "other AAD refused");
            expect(GeneralSecurityException.class, () -> a.open(withAad), "missing AAD refused");
            expect(GeneralSecurityException.class, () -> a.open(a.seal(msg), aad1),
                    "AAD where none was sealed refused");
        }

        // Calibration: never below 100 000.
        T.check(Vault.calibrate(1) >= 100_000, "calibrate floor");
        T.check(Vault.calibrate(0) >= 100_000, "calibrate floor at 0 ms");

        T.done();
    }
}
