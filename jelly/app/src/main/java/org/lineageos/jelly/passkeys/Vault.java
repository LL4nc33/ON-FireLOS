package org.lineageos.jelly.passkeys;

import java.io.Closeable;
import java.nio.CharBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.Arrays;

import javax.crypto.BadPaddingException;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Vault for all passkeys.
 *
 * <pre>
 *   S  = PBKDF2-HMAC-SHA256(NFC(passphrase), salt 16 bytes, iterations, 256 bits)
 *   W  = TeeMac(S)                      (RSA-2048 in the TEE, hashed, 32 bytes, AES-256 key)
 *   DK = 32 random bytes, stored under W with AES-256-GCM (header)
 *   Records: AES-256-GCM under DK, fresh 12-byte nonce per record
 * </pre>
 *
 * Header format (version 1, exactly 81 bytes):
 * {@code version(1) | salt(16) | iterations(4, big endian) | nonce(12) | wrappedDK(48)}.
 * The first 21 bytes (version, salt, iterations) are GCM additional data (AAD)
 * of the wrapped DK and therefore cannot be swapped.
 *
 * <p>The passphrase is normalized to Unicode NFC before PBKDF2: the same
 * passphrase from a different keyboard (e.g. "a" + diaeresis instead of "ä") opens
 * the same vault. If it is already NFC (the normal case), no copy is made;
 * otherwise a String of the normal form that cannot be zeroed stays behind.
 *
 * <p>Secrets: all internal {@code byte[]}/{@code char[]} (S, W, DK, the
 * passphrase copy in {@link PBEKeySpec}) are zeroed after use. The {@code char[]}
 * passed by the caller stays unchanged, the caller zeroes it.
 * Not zeroable are: Java {@code String}s (hence never hold a passphrase as a
 * String), the internal copy in {@link SecretKeySpec} and intermediate buffers of the
 * crypto providers.
 *
 * <p>Not thread-safe across instances; {@link Unlocked} synchronizes
 * its own methods.
 */
public final class Vault {
    public static final int VERSION = 1;
    public static final int MIN_CALIBRATED_ITERATIONS = 100_000;
    /**
     * Upper limit of the calibration, so that a measurement outlier does not lock you out;
     * also the upper limit for create/unlock/rewrap and Header.decode.
     */
    static final int MAX_CALIBRATED_ITERATIONS = 10_000_000;

    static final int SALT_LEN = 16;
    static final int NONCE_LEN = 12;
    static final int KEY_LEN = 32;
    static final int TAG_BITS = 128;
    static final int TAG_LEN = TAG_BITS / 8;
    static final int AAD_LEN = 1 + SALT_LEN + 4;
    static final int HEADER_LEN = AAD_LEN + NONCE_LEN + KEY_LEN + TAG_LEN;

    private static final int CALIBRATION_PROBE = 20_000;
    private static final SecureRandom RANDOM = new SecureRandom();

    private Vault() {
    }

    /** Wrong passphrase (or wrong TEE key, or tampered header). */
    public static final class BadPassphraseException extends GeneralSecurityException {
        public BadPassphraseException() {
            super("bad passphrase");
        }
    }

    /** Public part of the vault; contains nothing that is of use without the passphrase and the TEE. */
    public static final class Header {
        private final byte[] salt;
        private final int iterations;
        private final byte[] nonce;
        private final byte[] wrapped;

        Header(byte[] salt, int iterations, byte[] nonce, byte[] wrapped) {
            if (salt == null || salt.length != SALT_LEN) {
                throw new IllegalArgumentException("salt length");
            }
            checkIterations(iterations);
            if (nonce == null || nonce.length != NONCE_LEN) {
                throw new IllegalArgumentException("nonce length");
            }
            if (wrapped == null || wrapped.length != KEY_LEN + TAG_LEN) {
                throw new IllegalArgumentException("wrapped key length");
            }
            this.salt = salt.clone();
            this.iterations = iterations;
            this.nonce = nonce.clone();
            this.wrapped = wrapped.clone();
        }

        public byte[] salt() {
            return salt.clone();
        }

        public int iterations() {
            return iterations;
        }

        public byte[] nonce() {
            return nonce.clone();
        }

        public byte[] wrappedKey() {
            return wrapped.clone();
        }

        public byte[] encode() {
            byte[] out = new byte[HEADER_LEN];
            byte[] aad = aad(salt, iterations);
            System.arraycopy(aad, 0, out, 0, AAD_LEN);
            System.arraycopy(nonce, 0, out, AAD_LEN, NONCE_LEN);
            System.arraycopy(wrapped, 0, out, AAD_LEN + NONCE_LEN, wrapped.length);
            return out;
        }

        /** Reads exactly one header of version 1; anything else throws IllegalArgumentException. */
        public static Header decode(byte[] in) {
            if (in == null) {
                throw new IllegalArgumentException("no header");
            }
            if (in.length < 1 || (in[0] & 0xff) != VERSION) {
                throw new IllegalArgumentException("unsupported header version");
            }
            if (in.length != HEADER_LEN) {
                throw new IllegalArgumentException("header length " + in.length);
            }
            byte[] salt = Arrays.copyOfRange(in, 1, 1 + SALT_LEN);
            int p = 1 + SALT_LEN;
            int iterations = ((in[p] & 0xff) << 24) | ((in[p + 1] & 0xff) << 16)
                    | ((in[p + 2] & 0xff) << 8) | (in[p + 3] & 0xff);
            byte[] nonce = Arrays.copyOfRange(in, AAD_LEN, AAD_LEN + NONCE_LEN);
            byte[] wrapped = Arrays.copyOfRange(in, AAD_LEN + NONCE_LEN, HEADER_LEN);
            return new Header(salt, iterations, nonce, wrapped);
        }
    }

    /** Unlocked vault; holds DK until {@link #close()}. Do not keep it longer than necessary. */
    public static final class Unlocked implements Closeable {
        private byte[] dk;
        private Header header;

        private Unlocked(byte[] dk, Header header) {
            this.dk = dk;
            this.header = header;
        }

        public synchronized Header header() {
            return header;
        }

        /** Encrypts a record: {@code nonce(12) | ciphertext | tag(16)}. */
        public byte[] seal(byte[] plain) throws GeneralSecurityException {
            return seal(plain, null);
        }

        /** Like {@link #seal(byte[])}, with additional data (AAD) that {@link #open} needs again. */
        public synchronized byte[] seal(byte[] plain, byte[] aad) throws GeneralSecurityException {
            ensureOpen();
            byte[] nonce = random(NONCE_LEN);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(dk, "AES"),
                    new GCMParameterSpec(TAG_BITS, nonce));
            if (aad != null) {
                c.updateAAD(aad);
            }
            byte[] ct = c.doFinal(plain);
            byte[] out = new byte[NONCE_LEN + ct.length];
            System.arraycopy(nonce, 0, out, 0, NONCE_LEN);
            System.arraycopy(ct, 0, out, NONCE_LEN, ct.length);
            return out;
        }

        /** Decrypts a record from {@link #seal}; tampering throws. */
        public byte[] open(byte[] sealed) throws GeneralSecurityException {
            return open(sealed, null);
        }

        /** Like {@link #open(byte[])}; additional data different from sealing: error. */
        public synchronized byte[] open(byte[] sealed, byte[] aad)
                throws GeneralSecurityException {
            ensureOpen();
            if (sealed == null || sealed.length < NONCE_LEN + TAG_LEN) {
                throw new GeneralSecurityException("record too short");
            }
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(dk, "AES"),
                    new GCMParameterSpec(TAG_BITS, sealed, 0, NONCE_LEN));
            if (aad != null) {
                c.updateAAD(aad);
            }
            return c.doFinal(sealed, NONCE_LEN, sealed.length - NONCE_LEN);
        }

        /**
         * Wraps DK under a new passphrase (new salt, new nonce). Old
         * records stay readable; the old header no longer counts as current afterwards.
         */
        public synchronized Header rewrap(char[] newPass, int iterations, TeeMac tee)
                throws GeneralSecurityException {
            ensureOpen();
            checkIterations(iterations);
            header = wrap(dk, newPass, iterations, tee);
            return header;
        }

        /**
         * Restores an earlier header if a rewrap could not be
         * saved: the old one then stays valid on disk.
         */
        public synchronized void restoreHeader(Header old) {
            ensureOpen();
            header = old;
        }

        /** Zeroes DK. Afterwards seal/open/rewrap throw IllegalStateException. */
        @Override
        public synchronized void close() {
            if (dk != null) {
                Arrays.fill(dk, (byte) 0);
                dk = null;
            }
        }

        private void ensureOpen() {
            if (dk == null) {
                throw new IllegalStateException("vault closed");
            }
        }
    }

    /** Creates a new vault with a fresh DK. */
    public static Unlocked create(char[] pass, int iterations, TeeMac tee)
            throws GeneralSecurityException {
        checkIterations(iterations);
        byte[] dk = random(KEY_LEN);
        try {
            Header h = wrap(dk, pass, iterations, tee);
            return new Unlocked(dk, h);
        } catch (GeneralSecurityException | RuntimeException e) {
            Arrays.fill(dk, (byte) 0);
            throw e;
        }
    }

    /**
     * Unlocks with passphrase and TEE. Wrong passphrase, wrong TEE key
     * or tampered header: {@link BadPassphraseException}. Other errors
     * (e.g. TEE not available) remain GeneralSecurityException.
     */
    public static Unlocked unlock(Header h, char[] pass, TeeMac tee)
            throws GeneralSecurityException {
        byte[] w = deriveW(pass, h.salt, h.iterations, tee);
        byte[] dk;
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(w, "AES"),
                    new GCMParameterSpec(TAG_BITS, h.nonce));
            c.updateAAD(aad(h.salt, h.iterations));
            dk = c.doFinal(h.wrapped);
        } catch (BadPaddingException e) {
            // AEADBadTagException is a BadPaddingException.
            throw new BadPassphraseException();
        } finally {
            Arrays.fill(w, (byte) 0);
        }
        if (dk.length != KEY_LEN) {
            Arrays.fill(dk, (byte) 0);
            throw new GeneralSecurityException("data key length");
        }
        return new Unlocked(dk, h);
    }

    /**
     * Iterations for about {@code targetMillis} of PBKDF2 on this device:
     * measured with a fixed sample, extrapolated linearly, never below 100 000.
     */
    public static int calibrate(long targetMillis) throws GeneralSecurityException {
        char[] probePass = "calibration-probe".toCharArray();
        byte[] salt = random(SALT_LEN);
        long best = Long.MAX_VALUE;
        // Two runs, the faster one counts (the first run warms up JIT/provider).
        for (int i = 0; i < 2; i++) {
            long t0 = System.nanoTime();
            byte[] s = pbkdf2(probePass, salt, CALIBRATION_PROBE);
            long dt = System.nanoTime() - t0;
            Arrays.fill(s, (byte) 0);
            if (dt > 0 && dt < best) {
                best = dt;
            }
        }
        Arrays.fill(probePass, '\0');
        double scaled;
        if (best == Long.MAX_VALUE || targetMillis <= 0) {
            scaled = best == Long.MAX_VALUE ? MAX_CALIBRATED_ITERATIONS : 0;
        } else {
            scaled = (double) CALIBRATION_PROBE * (targetMillis * 1_000_000.0) / best;
        }
        if (!(scaled >= MIN_CALIBRATED_ITERATIONS)) {
            return MIN_CALIBRATED_ITERATIONS;
        }
        if (scaled >= MAX_CALIBRATED_ITERATIONS) {
            return MAX_CALIBRATED_ITERATIONS;
        }
        return (int) scaled;
    }

    /**
     * PBKDF2-HMAC-SHA256 over NFC(pass), 32 bytes. The passphrase copies (NFC copy,
     * KeySpec) are zeroed; {@code pass} itself stays unchanged.
     */
    static byte[] pbkdf2(char[] pass, byte[] salt, int iterations) throws GeneralSecurityException {
        if (pass == null) {
            throw new IllegalArgumentException("no passphrase");
        }
        char[] nfc = nfc(pass);
        PBEKeySpec spec = new PBEKeySpec(nfc, salt, iterations, KEY_LEN * 8);
        try {
            SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return f.generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
            Arrays.fill(nfc, '\0');
        }
    }

    /** Copy of {@code pass} in Unicode NFC; the caller zeroes it. */
    static char[] nfc(char[] pass) {
        CharBuffer in = CharBuffer.wrap(pass);
        if (Normalizer.isNormalized(in, Normalizer.Form.NFC)) {
            return pass.clone();
        }
        return Normalizer.normalize(in, Normalizer.Form.NFC).toCharArray();
    }

    private static Header wrap(byte[] dk, char[] pass, int iterations, TeeMac tee)
            throws GeneralSecurityException {
        byte[] salt = random(SALT_LEN);
        byte[] nonce = random(NONCE_LEN);
        byte[] w = deriveW(pass, salt, iterations, tee);
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(w, "AES"),
                    new GCMParameterSpec(TAG_BITS, nonce));
            c.updateAAD(aad(salt, iterations));
            return new Header(salt, iterations, nonce, c.doFinal(dk));
        } finally {
            Arrays.fill(w, (byte) 0);
        }
    }

    /** W = TeeMac(PBKDF2(...)); S is zeroed, the caller must zero W. */
    private static byte[] deriveW(char[] pass, byte[] salt, int iterations, TeeMac tee)
            throws GeneralSecurityException {
        if (tee == null) {
            throw new IllegalArgumentException("no TEE MAC");
        }
        byte[] s = pbkdf2(pass, salt, iterations);
        byte[] w;
        try {
            w = tee.mac(s);
        } finally {
            Arrays.fill(s, (byte) 0);
        }
        if (w == null || w.length != KEY_LEN) {
            if (w != null) {
                Arrays.fill(w, (byte) 0);
            }
            throw new GeneralSecurityException("TEE MAC must return " + KEY_LEN + " bytes");
        }
        return w;
    }

    private static byte[] aad(byte[] salt, int iterations) {
        byte[] a = new byte[AAD_LEN];
        a[0] = (byte) VERSION;
        System.arraycopy(salt, 0, a, 1, SALT_LEN);
        int p = 1 + SALT_LEN;
        a[p] = (byte) (iterations >>> 24);
        a[p + 1] = (byte) (iterations >>> 16);
        a[p + 2] = (byte) (iterations >>> 8);
        a[p + 3] = (byte) iterations;
        return a;
    }

    /**
     * 1 to {@link #MAX_CALIBRATED_ITERATIONS}. The upper limit also applies when
     * decoding: a flipped bit in the header must not trigger hours of PBKDF2.
     */
    private static void checkIterations(int iterations) {
        if (iterations < 1 || iterations > MAX_CALIBRATED_ITERATIONS) {
            throw new IllegalArgumentException(
                    "iterations must be 1.." + MAX_CALIBRATED_ITERATIONS);
        }
    }

    private static byte[] random(int len) {
        byte[] b = new byte[len];
        RANDOM.nextBytes(b);
        return b;
    }
}
