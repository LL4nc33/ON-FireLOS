package org.lineageos.jelly.passkeys;

import java.util.Arrays;

/** Minimal test helper for the host tests (no JUnit on the build host). */
public final class T {
    private static int count = 0;

    private T() {
    }

    public static void check(boolean cond, String msg) {
        count++;
        if (!cond) {
            fail("FAIL: " + msg);
        }
    }

    public static void eq(Object expected, Object actual, String msg) {
        count++;
        boolean same;
        if (expected instanceof byte[] && actual instanceof byte[]) {
            same = Arrays.equals((byte[]) expected, (byte[]) actual);
        } else {
            same = expected == null ? actual == null : expected.equals(actual);
        }
        if (!same) {
            fail("FAIL: " + msg + " expected=<" + show(expected) + "> actual=<" + show(actual) + ">");
        }
    }

    public static void done() {
        System.out.println("OK " + count);
    }

    private static String show(Object o) {
        if (o instanceof byte[]) {
            StringBuilder sb = new StringBuilder();
            for (byte b : (byte[]) o) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        }
        return String.valueOf(o);
    }

    private static void fail(String msg) {
        System.out.println(msg);
        new Throwable().printStackTrace(System.out);
        System.exit(1);
    }
}
