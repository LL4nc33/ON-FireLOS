package org.lineageos.jelly.passkeys;

import java.util.Arrays;

/**
 * A stored passkey (always discoverable, "resident"). Plain Java.
 *
 * <p>{@code pkcs8} is the private key in plain text; it exists only in
 * memory and in the sealed blob of {@link PasskeyStore}. After use,
 * call {@link #wipe()}.
 */
public final class Passkey {
    public final byte[] credId;
    /** Normalized rpId (lower case, ASCII/punycode), as checked by the caller. */
    public final String rpId;
    public final byte[] userHandle;
    /** May be null. */
    public final String userName;
    /** May be null. */
    public final String displayName;
    public final long created;
    /** 0 = never used to sign in yet. */
    public long lastUsed;
    /** Signature counter (u32); incremented before every signature. */
    public long counter;
    public final byte[] pkcs8;

    public Passkey(byte[] credId, String rpId, byte[] userHandle, String userName,
            String displayName, long created, long lastUsed, long counter, byte[] pkcs8) {
        if (credId == null || credId.length == 0 || rpId == null || rpId.isEmpty()
                || userHandle == null || pkcs8 == null || pkcs8.length == 0) {
            throw new IllegalArgumentException("incomplete passkey");
        }
        this.credId = credId;
        this.rpId = rpId;
        this.userHandle = userHandle;
        this.userName = userName;
        this.displayName = displayName;
        this.created = created;
        this.lastUsed = lastUsed;
        this.counter = counter;
        this.pkcs8 = pkcs8;
    }

    /** Overwrites the private key in memory; the passkey is unusable afterwards. */
    public void wipe() {
        Arrays.fill(pkcs8, (byte) 0);
    }
}
