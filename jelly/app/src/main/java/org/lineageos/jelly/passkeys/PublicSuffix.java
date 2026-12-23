package org.lineageos.jelly.passkeys;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.IDN;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Public Suffix List (publicsuffix.org), ICANN and PRIVATE sections alike.
 * Implements the list's algorithm with normal, wildcard ({@code *.}) and
 * exception ({@code !}) rules plus the implicit default rule {@code *}.
 * Rules are stored in punycode; lookups expect punycode hosts.
 */
public final class PublicSuffix {
    private final Set<String> rules = new HashSet<>();
    private final Set<String> exceptions = new HashSet<>();

    private PublicSuffix() {
    }

    /** Throws IOException on any rule it cannot convert; never skips a rule. */
    public static PublicSuffix load(InputStream in) throws IOException {
        PublicSuffix psl = new PublicSuffix();
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = r.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("//")) {
                continue;
            }
            // A rule is the first whitespace-delimited token of the line.
            int ws = indexOfWhitespace(line);
            String rule = ws < 0 ? line : line.substring(0, ws);
            boolean exception = rule.startsWith("!");
            if (exception) {
                rule = rule.substring(1);
            }
            String ascii = toAscii(rule);
            if (ascii == null) {
                // Fail closed: a skipped rule would let its suffix be claimed as an rpId.
                throw new IOException("invalid Public Suffix List rule: " + line);
            }
            (exception ? psl.exceptions : psl.rules).add(ascii);
        }
        return psl;
    }

    /** Number of rules loaded, exceptions included (for tests). */
    int size() {
        return rules.size() + exceptions.size();
    }

    /**
     * True if {@code host} is itself a public suffix (so nobody may claim it).
     * Anything malformed counts as a public suffix: the safe answer.
     */
    public boolean isPublicSuffix(String host) {
        if (host == null) {
            return true;
        }
        String h = host.toLowerCase(Locale.ROOT);
        if (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        if (h.isEmpty()) {
            return true;
        }
        for (int i = 0; i < h.length(); i++) {
            if (h.charAt(i) >= 0x80) {
                return true;
            }
        }
        String[] labels = h.split("\\.", -1);
        for (String l : labels) {
            if (l.isEmpty()) {
                return true;
            }
        }
        // An exception rule matching the host or one of its suffixes makes the
        // public suffix shorter than that suffix, hence shorter than the host.
        for (int i = 0; i < labels.length; i++) {
            if (exceptions.contains(join(labels, i))) {
                return false;
            }
        }
        // Otherwise the host is a public suffix exactly when some rule covers
        // all of its labels: the default rule "*" for a single label, the host
        // itself, or a wildcard over its parent.
        if (labels.length == 1) {
            return true;
        }
        return rules.contains(h) || rules.contains("*." + join(labels, 1));
    }

    private static String join(String[] labels, int from) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < labels.length; i++) {
            if (i > from) {
                sb.append('.');
            }
            sb.append(labels[i]);
        }
        return sb.toString();
    }

    private static int indexOfWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    /** Lower-case punycode form of a rule, label by label ("*" kept); null if invalid. */
    private static String toAscii(String rule) {
        String[] labels = rule.split("\\.", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < labels.length; i++) {
            String l = labels[i];
            if (l.isEmpty()) {
                return null;
            }
            if (!l.equals("*")) {
                try {
                    l = IDN.toASCII(l, IDN.ALLOW_UNASSIGNED);
                } catch (IllegalArgumentException e) {
                    return null;
                }
                if (l.isEmpty()) {
                    return null;
                }
            }
            if (i > 0) {
                sb.append('.');
            }
            sb.append(l.toLowerCase(Locale.ROOT));
        }
        return sb.toString();
    }
}
