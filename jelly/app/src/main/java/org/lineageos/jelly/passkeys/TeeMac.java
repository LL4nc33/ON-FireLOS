package org.lineageos.jelly.passkeys;

import java.security.GeneralSecurityException;

/**
 * Deterministic function with a non-exportable key in the
 * Android Keystore (TEE), on the tablet a raw RSA step (see KeystoreMac).
 * Every passphrase guess has to go through here, so a copied vault file
 * is worthless outside this device. The output must be 32 bytes long.
 */
public interface TeeMac {
    byte[] mac(byte[] data) throws GeneralSecurityException;
}
