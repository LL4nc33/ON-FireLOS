package org.lineageos.jelly.passkeys;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;

/**
 * Pure parts of the RSA step in the TEE (see KeystoreMac), without Android.
 *
 * <pre>
 *   input(Y)  = 0x00 | first 255 bytes of SHA-256(Y | 00000001) | SHA-256(Y | 00000002) | ...
 *               (counter 4 bytes big endian; 256 bytes, leading zero, so X &lt; n for any 2048-bit n)
 *   output(R) = SHA-256(R left-padded with zeros to 256 bytes)   (more than 256 bytes: error)
 *   Y0 = S,  Y_i = output(RSA_private_raw(input(Y_{i-1}))) for i = 1..CHIP_ROUNDS,  W = Y_CHIP_ROUNDS
 * </pre>
 *
 * Deterministic: same S, same key, same W. The rounds
 * run one after another, each needs the key in the TEE.
 */
public final class RsaPrf {
    /** Bytes of a 2048-bit RSA block. */
    public static final int BLOCK = 256;
    /** Sequential RSA operations in the TEE per passphrase guess. */
    public static final int CHIP_ROUNDS = 8;

    /** The raw RSA private-key operation (in the TEE on the device). */
    public interface RawRsa {
        byte[] apply(byte[] x) throws GeneralSecurityException;
    }

    private RsaPrf() {
    }

    /** W = Y_rounds of the chain above; {@code s} is left unchanged, intermediates zeroed. */
    public static byte[] chain(byte[] s, int rounds, RawRsa rsa) throws GeneralSecurityException {
        if (s == null || rounds < 1 || rsa == null) {
            throw new GeneralSecurityException("bad chain arguments");
        }
        byte[] y = s;
        for (int i = 0; i < rounds; i++) {
            byte[] x = input(y);
            if (y != s) {
                Arrays.fill(y, (byte) 0);
            }
            byte[] raw;
            try {
                raw = rsa.apply(x);
            } finally {
                Arrays.fill(x, (byte) 0);
            }
            y = output(raw);
        }
        return y;
    }

    /** X = 0x00 | the first 255 bytes of the counter-mode SHA-256 expansion of {@code s}. */
    public static byte[] input(byte[] s) throws GeneralSecurityException {
        if (s == null) {
            throw new GeneralSecurityException("no input");
        }
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] x = new byte[BLOCK];
        int pos = 1;  // x[0] stays 0
        for (int counter = 1; pos < BLOCK; counter++) {
            md.update(s);
            md.update(new byte[] {(byte) (counter >>> 24), (byte) (counter >>> 16),
                    (byte) (counter >>> 8), (byte) counter});
            byte[] block = md.digest();
            int n = Math.min(block.length, BLOCK - pos);
            System.arraycopy(block, 0, x, pos, n);
            pos += n;
            Arrays.fill(block, (byte) 0);
        }
        return x;
    }

    /**
     * SHA-256 of {@code raw} left-padded with zeros to 256 bytes, so a provider
     * that drops leading zero bytes gives the same W. Zeroes {@code raw}.
     */
    public static byte[] output(byte[] raw) throws GeneralSecurityException {
        if (raw == null || raw.length == 0 || raw.length > BLOCK) {
            if (raw != null) {
                Arrays.fill(raw, (byte) 0);
            }
            throw new GeneralSecurityException("bad RSA output length");
        }
        byte[] full = new byte[BLOCK];
        System.arraycopy(raw, 0, full, BLOCK - raw.length, raw.length);
        Arrays.fill(raw, (byte) 0);
        try {
            return MessageDigest.getInstance("SHA-256").digest(full);
        } finally {
            Arrays.fill(full, (byte) 0);
        }
    }
}
