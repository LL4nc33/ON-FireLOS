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

package org.lineageos.jelly.passkeys;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyInfo;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;

import javax.crypto.Cipher;

/**
 * The passkey vault's TEE step: {@link RsaPrf#CHIP_ROUNDS} sequential raw
 * RSA-2048 private-key operations with a non-exportable Android Keystore key.
 *
 * <pre>
 *   Y0 = S (the PBKDF2 output)
 *   X_i = 0x00 | first 255 bytes of SHA-256(Y_{i-1} | ctr 1) | SHA-256(Y_{i-1} | ctr 2) | ...
 *   Y_i = SHA-256(RSA_private_raw(X_i), left-padded to 256 bytes)   (RSA/ECB/NoPadding, DECRYPT)
 *   W  = Y_8
 * </pre>
 *
 * The leading zero byte keeps X below any 2048-bit modulus; the raw private
 * operation is deterministic, so the same S always gives the same W. Every
 * passphrase guess needs this key. The key lives in the TEE and the running
 * system cannot read it out, so a copied vault file alone does not help, and
 * even with root on the tablet each guess costs the 8 chip operations (PBKDF2
 * can be computed elsewhere).
 *
 * <p>Limit: this tablet's boot chain is open by design (the BootROM exploit used
 * to install ON-FireLOS). Someone holding the tablet and that tool may be able to
 * reach the TEE's keys; with the key extracted, guessing moves off the tablet at
 * GPU speed against PBKDF2 alone. Then the passphrase length is the real barrier,
 * hence {@link PassphraseRules}' minimum of 12 characters.
 *
 * <p>Why RSA: on the test device, a Fire HD 10 (2017) (Keymaster 3.0 over the legacy
 * keystore.mt8173.so) only RSA and EC keys live in the TEE; HMAC and AES keys
 * are software keys there (measured). {@link #isHardwareBacked()} reports the
 * truth at runtime for any device.
 *
 * The key is made on first use. A vault that already exists must not get a
 * fresh key silently - it could never be opened again and every attempt would
 * look like a wrong passphrase - so callers that open an existing vault use
 * {@link #existing()}, which refuses to create one and throws
 * {@link KeyMissingException} instead.
 */
public final class KeystoreMac implements TeeMac {

    static final String ALIAS = "jelly_passkeys_rsa";
    /** The HMAC key of the first build; only ever deleted. */
    private static final String OLD_HMAC_ALIAS = "jelly_passkeys_mac";
    private static final String PROVIDER = "AndroidKeyStore";
    private static final String TRANSFORMATION = "RSA/ECB/NoPadding";
    private static final Object LOCK = new Object();

    private final boolean mCreate;

    /**
     * The vault exists but its key is gone or unusable (Keystore wiped, or a
     * store from an older build): the vault can never be opened again. The way
     * out is "Delete all passkeys". Not a wrong passphrase, never counted.
     */
    public static final class KeyMissingException extends GeneralSecurityException {
        KeyMissingException(String message) {
            super(message);
        }
    }

    /** Creates the key if there is none (for a new vault). */
    public KeystoreMac() {
        this(true);
    }

    private KeystoreMac(boolean create) {
        mCreate = create;
    }

    /** Uses the existing key only; a missing key is an error, never a new key. */
    public static KeystoreMac existing() {
        return new KeystoreMac(false);
    }

    @Override
    public byte[] mac(byte[] data) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance(TRANSFORMATION);
        try {
            c.init(Cipher.DECRYPT_MODE, key(mCreate));
        } catch (KeyPermanentlyInvalidatedException e) {
            throw new KeyMissingException("passkey key invalidated");
        }
        return RsaPrf.chain(data, RsaPrf.CHIP_ROUNDS, c::doFinal);
    }

    /**
     * Removes the key (and the HMAC key of the first build), for "delete all
     * passkeys": the next vault gets a new one. Missing key: nothing to do.
     */
    public static void deleteKey() throws GeneralSecurityException {
        synchronized (LOCK) {
            KeyStore ks = keyStore();
            for (String alias : new String[] {ALIAS, OLD_HMAC_ALIAS}) {
                if (ks.containsAlias(alias)) {
                    ks.deleteEntry(alias);
                }
            }
        }
    }

    /**
     * True if the key lives in secure hardware (TEE); false if it is software
     * only or there is no key yet. Creates no key.
     */
    public static boolean isHardwareBacked() {
        try {
            PrivateKey key = key(false);
            KeyFactory f = KeyFactory.getInstance(key.getAlgorithm(), PROVIDER);
            KeyInfo info = f.getKeySpec(key, KeyInfo.class);
            return info.isInsideSecureHardware();
        } catch (GeneralSecurityException | RuntimeException e) {
            return false;
        }
    }

    private static PrivateKey key(boolean create) throws GeneralSecurityException {
        synchronized (LOCK) {
            KeyStore ks = keyStore();
            // A Keystore that fails to load the key (e.g. keystore daemon trouble)
            // stays a plain error: it may be temporary, and "delete all" would be wrong advice.
            Key k = ks.getKey(ALIAS, null);
            if (k instanceof PrivateKey) {
                return (PrivateKey) k;
            }
            if (k != null || ks.containsAlias(ALIAS)) {
                throw new KeyMissingException("passkey key has the wrong type");
            }
            if (!create) {
                throw new KeyMissingException("passkey key missing");
            }
            KeyPairGenerator g = KeyPairGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_RSA, PROVIDER);
            g.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(2048)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(false)
                    .build());
            return g.generateKeyPair().getPrivate();
        }
    }

    private static KeyStore keyStore() throws GeneralSecurityException {
        KeyStore ks = KeyStore.getInstance(PROVIDER);
        try {
            ks.load(null);
        } catch (IOException e) {
            throw new GeneralSecurityException("keystore unavailable", e);
        }
        return ks;
    }
}
