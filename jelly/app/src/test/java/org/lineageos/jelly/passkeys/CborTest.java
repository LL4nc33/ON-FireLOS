package org.lineageos.jelly.passkeys;

public final class CborTest {
    private CborTest() {
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) {
            sb.append(String.format("%02x", x & 0xff));
        }
        return sb.toString();
    }

    public static void main(String[] args) {
        T.eq("a163666d74646e6f6e65",
                hex(Cbor.map(1).text("fmt").text("none").toByteArray()), "fmt none map");
        T.eq("26", hex(new Cbor().integer(-7).toByteArray()), "-7");
        T.eq("00", hex(new Cbor().integer(0).toByteArray()), "0");
        T.eq("17", hex(new Cbor().integer(23).toByteArray()), "23");
        T.eq("1818", hex(new Cbor().integer(24).toByteArray()), "24");
        T.eq("18ff", hex(new Cbor().integer(255).toByteArray()), "255");
        T.eq("190100", hex(new Cbor().integer(256).toByteArray()), "256");
        T.eq("1a00010000", hex(new Cbor().integer(65536).toByteArray()), "65536");
        T.eq("20", hex(new Cbor().integer(-1).toByteArray()), "-1");
        T.eq("3818", hex(new Cbor().integer(-25).toByteArray()), "-25");
        T.eq("40", hex(new Cbor().bytes(new byte[0]).toByteArray()), "empty bytes");
        T.eq("420102", hex(new Cbor().bytes(new byte[]{1, 2}).toByteArray()), "2 bytes");

        StringBuilder s300 = new StringBuilder();
        for (int i = 0; i < 300; i++) {
            s300.append('a');
        }
        byte[] enc = new Cbor().text(s300.toString()).toByteArray();
        T.eq("79012c", hex(java.util.Arrays.copyOf(enc, 3)), "300 char text header");
        T.eq(303, enc.length, "300 char text length");

        // Umlaut: length in UTF-8 bytes
        T.eq("62c3a4", hex(new Cbor().text("ä").toByteArray()), "utf-8 length");

        // Map keys in the given order
        T.eq("a2" + "6161" + "01" + "6162" + "02",
                hex(Cbor.map(2).text("a").integer(1).text("b").integer(2).toByteArray()),
                "map order");
        T.eq("a2" + "6162" + "01" + "6161" + "02",
                hex(Cbor.map(2).text("b").integer(1).text("a").integer(2).toByteArray()),
                "map order as given");

        // COSE-key-like: negative keys
        T.eq("a12026", hex(Cbor.map(1).integer(-1).integer(-7).toByteArray()), "negative key");
        T.done();
    }
}
