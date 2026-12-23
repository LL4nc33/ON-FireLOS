package org.lineageos.jelly.passkeys;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class AuthenticatorTest {
    private AuthenticatorTest() {
    }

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

    private static byte[] sha256(byte[] in) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(in);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] r = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    private static boolean verify(byte[] spki, byte[] authData, byte[] cdh, byte[] sig)
            throws Exception {
        PublicKey pub = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(spki));
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initVerify(pub);
        s.update(concat(authData, cdh));
        return s.verify(sig);
    }

    private static long u32(byte[] ad, int off) {
        return ((ad[off] & 0xffL) << 24) | ((ad[off + 1] & 0xffL) << 16)
                | ((ad[off + 2] & 0xffL) << 8) | (ad[off + 3] & 0xffL);
    }

    private static boolean contains(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= hay.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static void write(File f, byte[] b) throws IOException {
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(b);
        }
    }

    public static void main(String[] args) throws Exception {
        authenticator();
        store();
        T.done();
    }

    private static void authenticator() throws Exception {
        final byte[] cdh = sha256("client data".getBytes("UTF-8"));
        final byte[] user = {1, 2, 3, 4};
        final List<Passkey> keys = new ArrayList<>();

        Authenticator.Created c = Authenticator.create(keys, "example.com", user, "mustermann",
                "Erika M.", cdh, null, 1000L);
        Passkey k = c.key;
        T.eq(32, k.credId.length, "credId 32 bytes");
        T.eq("example.com", k.rpId, "rpId stored");
        T.eq(user, k.userHandle, "userHandle stored");
        T.eq("mustermann", k.userName, "userName stored");
        T.eq("Erika M.", k.displayName, "displayName stored");
        T.eq(1000L, k.created, "created = now");
        T.eq(0L, k.counter, "counter starts at 0");
        T.check(k.pkcs8 != null && k.pkcs8.length > 0, "pkcs8 present");
        T.check(keys.isEmpty(), "create does not modify the list");

        // authData on create: rpIdHash | 0x45 | counter 0 | AAGUID | credId | COSE.
        byte[] ad = c.authData;
        T.eq(sha256("example.com".getBytes("UTF-8")), Arrays.copyOf(ad, 32), "rpIdHash");
        T.eq(0x45, ad[32] & 0xff, "create flags UP|UV|AT");
        T.eq(0L, u32(ad, 33), "create counter 0");
        T.eq(new byte[16], Arrays.copyOfRange(ad, 37, 53), "AAGUID zero");
        T.eq(32, ((ad[53] & 0xff) << 8) | (ad[54] & 0xff), "credId length");
        T.eq(k.credId, Arrays.copyOfRange(ad, 55, 87), "credId in authData");
        ECPublicKey pub = (ECPublicKey) KeyFactory.getInstance("EC")
                .generatePublic(new X509EncodedKeySpec(c.spki));
        T.eq(WebAuthnData.coseKey(pub), Arrays.copyOfRange(ad, 87, ad.length), "COSE key = spki");
        T.eq(WebAuthnData.attestationNone(ad), c.attestationObject, "attestation none");

        // Two sign-ins: counter 1, 2; signature verifiable with spki.
        Authenticator.Asserted a1 = Authenticator.getAssertion(k, cdh, 2000L);
        T.eq(1L, k.counter, "counter 1 after first assert");
        T.eq(2000L, k.lastUsed, "lastUsed set");
        T.eq(0x05, a1.authData[32] & 0xff, "get flags UP|UV");
        T.eq(37, a1.authData.length, "get authData without attested data");
        T.eq(1L, u32(a1.authData, 33), "authData counter 1");
        T.eq(Arrays.copyOf(ad, 32), Arrays.copyOf(a1.authData, 32), "same rpIdHash");
        T.check(verify(c.spki, a1.authData, cdh, a1.signature), "signature 1 verifies");
        Authenticator.Asserted a2 = Authenticator.getAssertion(k, cdh, 3000L);
        T.eq(2L, k.counter, "counter 2");
        T.eq(2L, u32(a2.authData, 33), "authData counter 2");
        T.check(verify(c.spki, a2.authData, cdh, a2.signature), "signature 2 verifies");
        T.check(!verify(c.spki, a2.authData, sha256(cdh), a2.signature),
                "signature bound to clientDataHash");
        T.eq(0x30, a2.signature[0] & 0xff, "DER signature");

        expect(IllegalArgumentException.class,
                () -> Authenticator.getAssertion(k, new byte[31], 1L), "short clientDataHash");
        final Passkey full = copy(k);
        full.counter = 0xFFFFFFFFL;
        expect(IllegalStateException.class, () -> Authenticator.getAssertion(full, cdh, 1L),
                "counter overflow refused");

        // Exclude list: same credId + same rpId -> error; different rpId -> created.
        keys.add(k);
        final List<byte[]> excl = Collections.singletonList(k.credId.clone());
        expect(Authenticator.ExcludedException.class,
                () -> Authenticator.create(keys, "example.com", user, "x", "x", cdh, excl, 1L),
                "excluded credential for same rpId");
        Authenticator.Created other = Authenticator.create(keys, "other.org", user, "x", "x",
                cdh, excl, 1L);
        T.check(other.key != null, "exclude with other rpId still creates");
        Authenticator.Created unrelated = Authenticator.create(keys, "example.com", user, "x",
                "x", cdh, Collections.singletonList(new byte[32]), 1L);
        T.check(unrelated.key != null, "unknown credId in exclude list creates");
        T.check(!Arrays.equals(unrelated.key.credId, k.credId), "fresh credId");

        expect(IllegalArgumentException.class,
                () -> Authenticator.create(keys, "", user, "x", "x", cdh, null, 1L), "empty rpId");
        expect(IllegalArgumentException.class,
                () -> Authenticator.create(keys, "a.b", new byte[0], "x", "x", cdh, null, 1L),
                "empty userHandle");
        expect(IllegalArgumentException.class,
                () -> Authenticator.create(keys, "a.b", new byte[65], "x", "x", cdh, null, 1L),
                "userHandle > 64 bytes");
        expect(IllegalArgumentException.class,
                () -> Authenticator.create(keys, "a.b", user, "x", "x", new byte[5], null, 1L),
                "bad clientDataHash");

        // Candidates: by rpId and allow list.
        keys.add(other.key);
        keys.add(unrelated.key);
        List<Passkey> all = Authenticator.candidates(keys, "example.com", null);
        T.eq(2, all.size(), "two for example.com");
        T.eq(2, Authenticator.candidates(keys, "example.com",
                new ArrayList<byte[]>()).size(), "empty allow list = all for rpId");
        List<Passkey> one = Authenticator.candidates(keys, "example.com",
                Collections.singletonList(k.credId.clone()));
        T.eq(1, one.size(), "allow list filters");
        T.check(one.get(0) == k, "allow list picks the right key");
        T.eq(0, Authenticator.candidates(keys, "other.org",
                Collections.singletonList(k.credId.clone())).size(),
                "allowed credId of another rpId not offered");
        T.eq(0, Authenticator.candidates(keys, "sub.example.com", null).size(),
                "rpId must match exactly");
        T.eq(0, Authenticator.candidates(keys, "EXAMPLE.com", null).size(),
                "no case folding here (caller normalises)");
    }

    private static Passkey copy(Passkey k) {
        return new Passkey(k.credId.clone(), k.rpId, k.userHandle.clone(), k.userName,
                k.displayName, k.created, k.lastUsed, k.counter, k.pkcs8.clone());
    }

    private static void store() throws Exception {
        final TeeMac tee = fakeTee((byte) 0x11);
        final char[] pass = "richtig-passwort".toCharArray();
        File dir = Files.createTempDirectory("pkstore").toFile();
        final File f = new File(dir, "passkeys.bin");
        try {
            final PasskeyStore st = new PasskeyStore(f);
            T.check(!st.exists(), "no file yet");
            T.eq(0, st.failures(), "no failures without file");
            T.eq(0, st.failureState().count, "failureState without file");
            T.eq(0L, st.waitMillis(new Lockout.Clock(1, 1L)), "no wait without file");

            final byte[] cdh = new byte[32];
            List<Passkey> keys = new ArrayList<>();
            keys.add(Authenticator.create(keys, "example.com", new byte[] {9}, "mustermann",
                    "Erika ä", cdh, null, 10L).key);
            keys.add(Authenticator.create(keys, "other.org", new byte[] {8, 8}, null,
                    null, cdh, null, 20L).key);
            Authenticator.getAssertion(keys.get(0), cdh, 30L);

            final Vault.Unlocked u = Vault.create(pass, 1000, tee);
            st.save(u.header(), keys, u);
            T.check(st.exists(), "file exists after save");
            T.check(!new File(dir, "passkeys.bin.tmp").exists(), "no temp file left");
            T.eq(u.header().encode(), st.header().encode(), "header stored");

            // Nothing in plain text: neither names nor rpId nor keys.
            byte[] raw = Files.readAllBytes(f.toPath());
            T.check(!contains(raw, "example.com".getBytes("UTF-8")), "rpId not in plain text");
            T.check(!contains(raw, "mustermann".getBytes("UTF-8")), "userName not in plain text");
            T.check(!contains(raw, keys.get(0).credId), "credId not in plain text");
            T.check(!contains(raw, keys.get(0).pkcs8), "private key not in plain text");

            // Round trip through a new instance and a fresh unlock.
            Vault.Unlocked u2 = Vault.unlock(new PasskeyStore(f).header(), pass, tee);
            List<Passkey> back = new PasskeyStore(f).load(u2);
            T.eq(2, back.size(), "two records back");
            for (int i = 0; i < 2; i++) {
                Passkey a = keys.get(i);
                Passkey b = back.get(i);
                T.eq(a.credId, b.credId, "credId " + i);
                T.eq(a.rpId, b.rpId, "rpId " + i);
                T.eq(a.userHandle, b.userHandle, "userHandle " + i);
                T.eq(a.userName, b.userName, "userName " + i);
                T.eq(a.displayName, b.displayName, "displayName " + i);
                T.eq(a.created, b.created, "created " + i);
                T.eq(a.lastUsed, b.lastUsed, "lastUsed " + i);
                T.eq(a.counter, b.counter, "counter " + i);
                T.eq(a.pkcs8, b.pkcs8, "pkcs8 " + i);
            }
            // Loaded key keeps signing, counter keeps counting.
            Authenticator.Asserted as = Authenticator.getAssertion(back.get(0), cdh, 40L);
            T.eq(2L, u32(as.authData, 33), "counter continues after reload");

            // Empty list is valid.
            st.save(u.header(), new ArrayList<Passkey>(), u);
            T.eq(0, st.load(u2).size(), "empty list round trip");
            st.save(u.header(), keys, u);

            // Header must match the unlocked vault.
            final Vault.Unlocked foreign = Vault.create(pass, 1000, tee);
            final List<Passkey> fk = keys;
            expect(IllegalArgumentException.class, () -> st.save(foreign.header(), fk, u),
                    "header of another vault refused");
            foreign.close();

            // Failed attempts: unencrypted, survive across instances;
            // anchor is the monotonic clock together with the boot ID, not the wall clock.
            st.recordFailure(new Lockout.Clock(3, 111L));
            PasskeyStore.Failures before = st.recordFailure(new Lockout.Clock(3, 222L));
            T.eq(1, before.count, "recordFailure returns the state before");
            T.eq(111L, before.elapsed, "state before: elapsed");
            PasskeyStore st2 = new PasskeyStore(f);
            T.eq(2, st2.failures(), "failures persist");
            PasskeyStore.Failures fs = st2.failureState();
            T.eq(2, fs.count, "failureState count");
            T.eq(3, fs.boot, "failureState boot");
            T.eq(222L, fs.elapsed, "failureState elapsed");
            T.eq(0L, st2.waitMillis(new Lockout.Clock(3, 300L)), "no wait below 5 failures");
            T.check(!new File(dir, "passkeys.bin.tmp").exists(), "no temp file after failure");
            T.eq(2, new PasskeyStore(f).load(u2).size(), "records intact after recordFailure");
            // Undo (an error that was not a wrong passphrase).
            st2.restoreFailures(before);
            T.eq(1, new PasskeyStore(f).failures(), "restore puts the count back");
            T.eq(111L, new PasskeyStore(f).failureState().elapsed, "restore puts the anchor back");
            st2.recordFailure(new Lockout.Clock(3, 222L));
            st2.save(u.header(), keys, u);
            T.eq(2, new PasskeyStore(f).failures(), "save keeps failure state");
            T.eq(222L, new PasskeyStore(f).failureState().elapsed, "save keeps the anchor");

            // Lockout: 5 failures in the same boot run down by the monotonic clock.
            for (int i = 0; i < 3; i++) {
                st2.recordFailure(new Lockout.Clock(3, 1_000L));
            }
            T.eq(5, st2.failures(), "5 failures");
            T.eq(30_000L, st2.waitMillis(new Lockout.Clock(3, 1_000L)), "locked 30 s");
            T.eq(20_000L, st2.waitMillis(new Lockout.Clock(3, 11_000L)), "10 s later: 20 s");
            // Reboot: full wait time from now, anchor set again and stored.
            T.eq(30_000L, st2.waitMillis(new Lockout.Clock(4, 50L)), "after reboot: full wait");
            fs = new PasskeyStore(f).failureState();
            T.eq(4, fs.boot, "re-anchored boot stored");
            T.eq(50L, fs.elapsed, "re-anchored elapsed stored");
            T.eq(5, fs.count, "re-anchor keeps the count");
            T.eq(25_000L, st2.waitMillis(new Lockout.Clock(4, 5_050L)), "then it runs down");
            T.eq(0L, st2.waitMillis(new Lockout.Clock(4, 30_050L)), "and ends");
            T.eq(2, new PasskeyStore(f).load(u2).size(), "records intact after re-anchor");

            st2.resetFailures();
            T.eq(0, new PasskeyStore(f).failures(), "reset persists");
            T.eq(0L, new PasskeyStore(f).failureState().elapsed, "reset clears the anchor");
            T.eq(2, new PasskeyStore(f).load(u2).size(), "records intact after reset");

            // Without boot ID (BOOT_COUNT missing): full wait time from the first
            // query, then it runs down instead of starting over on every query.
            final int unknown = Lockout.UNKNOWN_BOOT;
            for (int i = 0; i < 5; i++) {
                st2.recordFailure(new Lockout.Clock(unknown, 1_000L));
            }
            T.eq(30_000L, st2.waitMillis(new Lockout.Clock(unknown, 900_000L)),
                    "unknown boot: full wait from now");
            T.eq(20_000L, st2.waitMillis(new Lockout.Clock(unknown, 910_000L)),
                    "unknown boot: runs down");
            T.eq(0L, st2.waitMillis(new Lockout.Clock(unknown, 930_000L)),
                    "unknown boot: ends");
            st2.resetFailures();
            T.eq(0, new PasskeyStore(f).failures(), "reset after unknown boot");

            // Records are sealed with additional data (magic + format); that a blob without
            // it does not open is tested in VaultTest. Here only the format is pinned.
            T.check(PasskeyStore.FORMAT == 2, "store format 2");

            // Passphrase change: new header in the same write, the old one disappears.
            final byte[] oldHeader = u.header().encode();
            final char[] newPass = "neues-passwort-1".toCharArray();
            u.rewrap(newPass, 1000, tee);
            st.save(u.header(), keys, u);
            raw = Files.readAllBytes(f.toPath());
            T.check(!contains(raw, Arrays.copyOfRange(oldHeader, 1, 17)), "old salt gone");
            T.check(!contains(raw, Arrays.copyOfRange(oldHeader, 33, 81)), "old wrapped DK gone");
            final Vault.Header nh = new PasskeyStore(f).header();
            expect(Vault.BadPassphraseException.class, () -> Vault.unlock(nh, pass, tee),
                    "old passphrase fails after rewrap");
            Vault.Unlocked u3 = Vault.unlock(nh, newPass, tee);
            T.eq(2, new PasskeyStore(f).load(u3).size(), "records with new passphrase");
            u3.close();

            // Damaged files -> IOException, never an empty list.
            final byte[] good = Files.readAllBytes(f.toPath());
            final Vault.Unlocked uu = u;
            for (int len = 0; len < good.length; len += (len < 120 ? 1 : 7)) {
                write(f, Arrays.copyOf(good, len));
                final int at = len;
                expect(IOException.class, () -> new PasskeyStore(f).load(uu),
                        "truncated to " + at + " -> IOException on load");
                if (len < 4 + 1 + 4 + Vault.HEADER_LEN + 4 + 4 + 8) {
                    expect(IOException.class, () -> new PasskeyStore(f).header(),
                            "truncated to " + at + " -> IOException on header");
                }
            }
            write(f, Arrays.copyOf(good, good.length + 1));
            expect(IOException.class, () -> new PasskeyStore(f).load(uu), "trailing byte");
            byte[] bad = good.clone();
            bad[0] ^= 1;
            write(f, bad);
            expect(IOException.class, () -> new PasskeyStore(f).header(), "bad magic");
            expect(IOException.class, () -> new PasskeyStore(f).failures(), "bad magic failures");
            bad = good.clone();
            bad[4] = 1;
            write(f, bad);
            expect(IOException.class, () -> new PasskeyStore(f).header(), "old format version 1");
            bad = good.clone();
            bad[bad.length - 3] ^= 1;
            write(f, bad);
            expect(IOException.class, () -> new PasskeyStore(f).load(uu), "flipped sealed byte");
            bad = good.clone();
            bad[8] ^= 1; // header length
            write(f, bad);
            expect(IOException.class, () -> new PasskeyStore(f).header(), "bad header length");
            write(f, new byte[0]);
            expect(IOException.class, () -> new PasskeyStore(f).failures(), "empty file");
            expect(IOException.class, () -> new PasskeyStore(f).recordFailure(new Lockout.Clock(1, 5L)),
                    "recordFailure on damaged file");

            // Opened with a foreign vault -> error, no empty list.
            write(f, good);
            final Vault.Unlocked alien = Vault.create(pass, 1000, tee);
            expect(IOException.class, () -> new PasskeyStore(f).load(alien),
                    "foreign data key -> IOException");
            alien.close();

            // Write fails (temp path blocked) -> IOException, old file stays.
            final File blocker = new File(dir, "passkeys.bin.tmp");
            T.check(blocker.mkdir() && new File(blocker, "x").createNewFile(), "block temp path");
            final List<Passkey> one = keys.subList(0, 1);
            expect(IOException.class, () -> st.save(uu.header(), one, uu), "save fails");
            expect(IOException.class, () -> st.recordFailure(new Lockout.Clock(1, 9L)),
                    "recordFailure fails");
            T.eq(good, Files.readAllBytes(f.toPath()), "old file untouched after failed write");
            T.eq(2, new PasskeyStore(f).load(uu).size(), "old records still load");
            new File(blocker, "x").delete();
            blocker.delete();

            // Delete everything.
            new File(dir, "passkeys.bin.tmp").createNewFile();
            st.deleteAll();
            T.check(!f.exists(), "deleteAll removes file");
            T.check(!new File(dir, "passkeys.bin.tmp").exists(), "deleteAll removes temp file");
            T.check(!st.exists(), "exists() false after deleteAll");
            T.eq(0, st.failures(), "no failures after deleteAll");
            expect(IOException.class, () -> st.header(), "header() without file");
            expect(IOException.class, () -> st.load(uu), "load() without file");
            expect(IOException.class, () -> st.recordFailure(new Lockout.Clock(1, 1L)),
                    "recordFailure without file");
            st.deleteAll(); // twice is not an error
            u.close();
            u2.close();
        } finally {
            File[] left = dir.listFiles();
            if (left != null) {
                for (File x : left) {
                    x.delete();
                }
            }
            dir.delete();
        }
    }
}
