package org.lineageos.jelly.passkeys;

import java.util.Locale;

/**
 * WebAuthn relying party id check: a page on {@code originHost} may use
 * {@code rpId} only if it is that host or one of its parent domains, and not
 * a public suffix. Hosts are expected in punycode (as {@code Uri.getHost()}).
 */
public final class RpId {
    private RpId() {
    }

    /**
     * Lower-case host without one trailing dot, or null if it is empty,
     * non-ASCII, has an empty label, contains characters other than
     * letters, digits, '-' and '_', or is an IP address.
     */
    public static String normalize(String host) {
        if (host == null) {
            return null;
        }
        String h = host;
        if (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        if (h.isEmpty()) {
            return null;
        }
        for (int i = 0; i < h.length(); i++) {
            char c = h.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.';
            // Also rejects non-ASCII, ':' and '[' (IPv6), ports and userinfo.
            if (!ok) {
                return null;
            }
        }
        h = h.toLowerCase(Locale.ROOT);
        String[] labels = h.split("\\.", -1);
        for (String l : labels) {
            if (l.isEmpty()) {
                return null;
            }
        }
        // A host whose last label is a number is an IPv4 address (URL standard).
        if (isNumber(labels[labels.length - 1])) {
            return null;
        }
        return h;
    }

    public static boolean allowed(String rpId, String originHost, PublicSuffix psl) {
        String rp = normalize(rpId);
        String host = normalize(originHost);
        if (rp == null || host == null || psl == null) {
            return false;
        }
        if (!host.equals(rp) && !host.endsWith("." + rp)) {
            return false;
        }
        return !psl.isPublicSuffix(rp);
    }

    private static boolean isNumber(String label) {
        String digits = label;
        boolean hex = false;
        if (label.startsWith("0x")) {
            digits = label.substring(2);
            hex = true;
            if (digits.isEmpty()) {
                return true;
            }
        }
        for (int i = 0; i < digits.length(); i++) {
            char c = digits.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (hex && c >= 'a' && c <= 'f');
            if (!ok) {
                return false;
            }
        }
        return true;
    }
}
