package org.lineageos.jelly.passkeys;

import java.math.BigInteger;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.KeyFactory;
import java.util.Arrays;

public final class WebAuthnDataTest {
    private WebAuthnDataTest() {
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) {
            sb.append(String.format("%02x", x & 0xff));
        }
        return sb.toString();
    }

    private static byte[] sha(String s) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(s.getBytes("UTF-8"));
    }

    private static ECPublicKey newKey() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return (ECPublicKey) g.generateKeyPair().getPublic();
    }

    private static byte[] pad32(BigInteger v) {
        byte[] r = new byte[32];
        byte[] b = v.toByteArray();
        int len = b.length;
        int off = 0;
        if (len > 32) {
            off = len - 32;
            len = 32;
        }
        System.arraycopy(b, off, r, 32 - len, len);
        return r;
    }

    /** Reads a CBOR item at pos[0]; returns Long, byte[] or Object[] (map as pairs). */
    private static Object dec(byte[] d, int[] pos) {
        int ib = d[pos[0]++] & 0xff;
        int major = ib >> 5;
        long v = ib & 31;
        if (v == 24) {
            v = d[pos[0]++] & 0xff;
        } else if (v == 25) {
            v = ((d[pos[0]] & 0xff) << 8) | (d[pos[0] + 1] & 0xff);
            pos[0] += 2;
        }
        switch (major) {
            case 0:
                return Long.valueOf(v);
            case 1:
                return Long.valueOf(-1 - v);
            case 2: {
                byte[] r = Arrays.copyOfRange(d, pos[0], pos[0] + (int) v);
                pos[0] += (int) v;
                return r;
            }
            case 5: {
                Object[] r = new Object[(int) v * 2];
                for (int i = 0; i < r.length; i++) {
                    r[i] = dec(d, pos);
                }
                return r;
            }
            default:
                throw new IllegalStateException("major " + major);
        }
    }

    public static void main(String[] args) throws Exception {
        // clientDataJSON
        byte[] cd = WebAuthnData.clientDataJson("webauthn.get", new byte[]{1, 2, 3, 4},
                "https://a.example");
        T.eq("{\"type\":\"webauthn.get\",\"challenge\":\"AQIDBA\","
                        + "\"origin\":\"https://a.example\",\"crossOrigin\":false}",
                new String(cd, "UTF-8"), "clientData");
        byte[] cd2 = WebAuthnData.clientDataJson("webauthn.create", new byte[]{1},
                "https://a.example/\"x\\y");
        T.check(new String(cd2, "UTF-8").contains("\"origin\":\"https://a.example/\\\"x\\\\y\""),
                "origin escaped");

        // authData get
        byte[] ad = WebAuthnData.authData("example.com", 0x05, 7, null, null);
        T.eq(37, ad.length, "get length");
        T.eq(hex(sha("example.com")), hex(Arrays.copyOf(ad, 32)), "rpIdHash");
        T.eq(0x05, ad[32] & 0xff, "flags get");
        T.eq("00000007", hex(Arrays.copyOfRange(ad, 33, 37)), "counter BE");

        // authData create
        ECPublicKey key = newKey();
        byte[] credId = new byte[32];
        for (int i = 0; i < credId.length; i++) {
            credId[i] = (byte) (i + 1);
        }
        byte[] cr = WebAuthnData.authData("example.com", 0x45, 0, credId, key);
        T.eq(hex(sha("example.com")), hex(Arrays.copyOf(cr, 32)), "create rpIdHash");
        T.eq(0x45, cr[32] & 0xff, "flags create");
        T.eq("00000000", hex(Arrays.copyOfRange(cr, 33, 37)), "counter 0");
        T.eq(hex(new byte[16]), hex(Arrays.copyOfRange(cr, 37, 53)), "aaguid zero");
        T.eq("0020", hex(Arrays.copyOfRange(cr, 53, 55)), "credId length");
        T.eq(hex(credId), hex(Arrays.copyOfRange(cr, 55, 87)), "credId");
        int[] pos = {87};
        Object[] m = (Object[]) dec(cr, pos);
        T.eq(cr.length, pos[0], "cose is the tail");
        T.eq(10, m.length, "cose 5 pairs");
        T.eq(Long.valueOf(1), m[0], "k1");
        T.eq(Long.valueOf(2), m[1], "kty EC2");
        T.eq(Long.valueOf(3), m[2], "k3");
        T.eq(Long.valueOf(-7), m[3], "alg");
        T.eq(Long.valueOf(-1), m[4], "k-1");
        T.eq(Long.valueOf(1), m[5], "crv P-256");
        T.eq(Long.valueOf(-2), m[6], "k-2");
        T.eq(hex(pad32(key.getW().getAffineX())), hex((byte[]) m[7]), "x");
        T.eq(Long.valueOf(-3), m[8], "k-3");
        T.eq(hex(pad32(key.getW().getAffineY())), hex((byte[]) m[9]), "y");

        // short x coordinate gets padded
        ECParameterSpec spec = key.getParams();
        ECPoint w = new ECPoint(new BigInteger(1, new byte[]{
                9, 8, 7, 6, 5, 4, 3, 2, 1, 9, 8, 7, 6, 5, 4, 3, 2, 1, 9, 8, 7, 6, 5, 4, 3, 2, 1,
                9, 8, 7, 6}), key.getW().getAffineY());
        ECPublicKey shortX = new ECPublicKey() {
            public ECPoint getW() {
                return w;
            }

            public ECParameterSpec getParams() {
                return spec;
            }

            public String getAlgorithm() {
                return "EC";
            }

            public String getFormat() {
                return "X.509";
            }

            public byte[] getEncoded() {
                return null;
            }
        };
        byte[] cose = WebAuthnData.coseKey(shortX);
        int[] p2 = {0};
        Object[] m2 = (Object[]) dec(cose, p2);
        byte[] x = (byte[]) m2[7];
        T.eq(32, x.length, "x padded length");
        T.eq(0, x[0] & 0xff, "x leading zero");
        T.eq(9, x[1] & 0xff, "x first real byte");
        T.eq(32, ((byte[]) m2[9]).length, "y length");

        // attestation none
        byte[] att = WebAuthnData.attestationNone(ad);
        String h = hex(att);
        T.check(h.startsWith("a363666d74646e6f6e65"), "starts with fmt none: " + h);
        T.eq("a363666d74646e6f6e65" + "67" + "61747453746d74" + "a0"
                + "68" + "6175746844617461" + "5825" + hex(ad), h, "full structure");
        T.done();
    }
}
