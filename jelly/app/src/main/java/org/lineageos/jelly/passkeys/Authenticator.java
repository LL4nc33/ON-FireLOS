package org.lineageos.jelly.passkeys;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Software authenticator: ES256 (P-256), attestation "none", flags on creation
 * UP|UV|AT (0x45), on sign-in UP|UV (0x05). Plain Java.
 *
 * <p>All rpId comparisons are exact; the caller passes the rpId already
 * normalized and checked against the origin. This class does not check
 * user confirmation; the dialog does that beforehand.
 */
public final class Authenticator {
    static final int FLAGS_CREATE = 0x45;
    static final int FLAGS_GET = 0x05;
    static final int CRED_ID_LEN = 32;
    static final int MAX_USER_HANDLE = 64;
    static final long MAX_COUNTER = 0xFFFFFFFFL;

    private static final SecureRandom RANDOM = new SecureRandom();

    private Authenticator() {
    }

    /** excludeCredentials contains a stored passkey for this rpId. */
    public static final class ExcludedException extends Exception {
        public ExcludedException() {
            super("credential excluded");
        }
    }

    public static final class Created {
        /** New passkey; the caller adds it to the list and saves. */
        public final Passkey key;
        public final byte[] attestationObject;
        public final byte[] authData;
        /** Public key as SubjectPublicKeyInfo (X.509, DER). */
        public final byte[] spki;

        Created(Passkey key, byte[] attestationObject, byte[] authData, byte[] spki) {
            this.key = key;
            this.attestationObject = attestationObject;
            this.authData = authData;
            this.spki = spki;
        }
    }

    public static final class Asserted {
        public final byte[] authData;
        /** ECDSA signature (DER) over authData || clientDataHash. */
        public final byte[] signature;

        Asserted(byte[] authData, byte[] signature) {
            this.authData = authData;
            this.signature = signature;
        }
    }

    /**
     * Creates a new discoverable passkey (counter 0). The list is only
     * read (exclusion check), not modified.
     *
     * @throws ExcludedException if {@code exclude} contains the credId of a stored
     *         passkey with the same rpId
     */
    public static Created create(List<Passkey> existing, String rpId, byte[] userHandle,
            String userName, String displayName, byte[] clientDataHash, List<byte[]> exclude,
            long now) throws ExcludedException, GeneralSecurityException {
        if (rpId == null || rpId.isEmpty()) {
            throw new IllegalArgumentException("rpId");
        }
        if (userHandle == null || userHandle.length == 0 || userHandle.length > MAX_USER_HANDLE) {
            throw new IllegalArgumentException("userHandle must be 1..64 bytes");
        }
        checkHash(clientDataHash);
        if (exclude != null && existing != null) {
            for (Passkey p : existing) {
                if (!rpId.equals(p.rpId)) {
                    continue;
                }
                for (byte[] id : exclude) {
                    if (id != null && Arrays.equals(id, p.credId)) {
                        throw new ExcludedException();
                    }
                }
            }
        }

        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
        KeyPair kp = g.generateKeyPair();
        ECPublicKey pub = (ECPublicKey) kp.getPublic();
        byte[] pkcs8 = kp.getPrivate().getEncoded();
        if (pkcs8 == null) {
            throw new GeneralSecurityException("private key not encodable");
        }
        byte[] credId = new byte[CRED_ID_LEN];
        RANDOM.nextBytes(credId);

        Passkey key = new Passkey(credId, rpId, userHandle.clone(), userName, displayName,
                now, 0L, 0L, pkcs8);
        byte[] authData = WebAuthnData.authData(rpId, FLAGS_CREATE, 0L, credId, pub);
        return new Created(key, WebAuthnData.attestationNone(authData), authData,
                pub.getEncoded());
    }

    /**
     * Stored passkeys for exactly this rpId; if {@code allow} is not empty,
     * only the credIds listed there. Empty or missing list = all of the rpId.
     */
    public static List<Passkey> candidates(List<Passkey> all, String rpId, List<byte[]> allow) {
        List<Passkey> out = new ArrayList<>();
        if (all == null || rpId == null) {
            return out;
        }
        for (Passkey p : all) {
            if (!rpId.equals(p.rpId)) {
                continue;
            }
            if (allow == null || allow.isEmpty()) {
                out.add(p);
                continue;
            }
            for (byte[] id : allow) {
                if (id != null && Arrays.equals(id, p.credId)) {
                    out.add(p);
                    break;
                }
            }
        }
        return out;
    }

    /**
     * Sign-in: first increments {@code counter} and sets {@code lastUsed}, then
     * signs {@code authData || clientDataHash} with SHA256withECDSA. The
     * caller saves the changed passkey afterwards.
     * ({@code assert} is a keyword in Java, hence the CTAP2 name.)
     */
    public static Asserted getAssertion(Passkey key, byte[] clientDataHash, long now)
            throws GeneralSecurityException {
        checkHash(clientDataHash);
        if (key.counter < 0 || key.counter >= MAX_COUNTER) {
            throw new IllegalStateException("signature counter exhausted");
        }
        key.counter++;
        key.lastUsed = now;
        byte[] authData = WebAuthnData.authData(key.rpId, FLAGS_GET, key.counter, null, null);

        PrivateKey priv = KeyFactory.getInstance("EC")
                .generatePrivate(new PKCS8EncodedKeySpec(key.pkcs8));
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(priv);
        s.update(authData);
        s.update(clientDataHash);
        return new Asserted(authData, s.sign());
    }

    private static void checkHash(byte[] h) {
        if (h == null || h.length != 32) {
            throw new IllegalArgumentException("clientDataHash must be 32 bytes");
        }
    }
}
