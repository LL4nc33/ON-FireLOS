package org.lineageos.jelly.passkeys;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.ECPublicKey;

/**
 * WebAuthn/CTAP2 data structures: clientDataJSON, authenticatorData, COSE key and
 * the attestation object (fmt "none"). Plain Java.
 */
public final class WebAuthnData {
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private WebAuthnData() {
    }

    /** clientDataJSON; key order type, challenge, origin, crossOrigin. */
    public static byte[] clientDataJson(String type, byte[] challenge, String origin) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"type\":");
        quote(sb, type);
        sb.append(",\"challenge\":\"").append(B64.url(challenge)).append("\",\"origin\":");
        quote(sb, origin);
        sb.append(",\"crossOrigin\":false}");
        return sb.toString().getBytes(UTF8);
    }

    /**
     * authenticatorData: SHA-256(rpId) || flags || counter (u32 BE), if credId != null
     * additionally AAGUID (16 zero bytes) || length (u16 BE) || credId || COSE key.
     */
    public static byte[] authData(String rpId, int flags, long counter, byte[] credId,
            ECPublicKey key) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] hash = sha256(rpId.getBytes(UTF8));
        out.write(hash, 0, hash.length);
        out.write(flags & 0xff);
        for (int s = 24; s >= 0; s -= 8) {
            out.write((int) (counter >> s) & 0xff);
        }
        if (credId != null) {
            byte[] zero = new byte[16];
            out.write(zero, 0, zero.length);
            out.write((credId.length >> 8) & 0xff);
            out.write(credId.length & 0xff);
            out.write(credId, 0, credId.length);
            byte[] cose = coseKey(key);
            out.write(cose, 0, cose.length);
        }
        return out.toByteArray();
    }

    /** COSE_Key {1:2, 3:-7, -1:1, -2:x, -3:y} (EC2, ES256, P-256), coordinates 32 bytes. */
    public static byte[] coseKey(ECPublicKey key) {
        return Cbor.map(5)
                .integer(1).integer(2)
                .integer(3).integer(-7)
                .integer(-1).integer(1)
                .integer(-2).bytes(pad32(key.getW().getAffineX()))
                .integer(-3).bytes(pad32(key.getW().getAffineY()))
                .toByteArray();
    }

    /** Attestation object {"fmt":"none","attStmt":{},"authData":...}. */
    public static byte[] attestationNone(byte[] authData) {
        return Cbor.map(3)
                .text("fmt").text("none")
                .text("attStmt").raw(Cbor.map(0).toByteArray())
                .text("authData").bytes(authData)
                .toByteArray();
    }

    private static byte[] pad32(BigInteger v) {
        byte[] b = v.toByteArray();
        byte[] r = new byte[32];
        int len = Math.min(b.length, 32);
        // strip the leading sign zero byte (33 bytes), pad short values on the left
        System.arraycopy(b, b.length - len, r, 32 - len, len);
        return r;
    }

    private static byte[] sha256(byte[] in) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(in);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void quote(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
    }
}
