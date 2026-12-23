package org.lineageos.jelly.passkeys;

/**
 * Text from the page (account name, display name) before it appears in the dialog
 * or is stored. Plain Java.
 */
public final class PasskeyText {
    /** WebAuthn allows authenticators to truncate names to 64 bytes; we truncate to 64 characters. */
    public static final int MAX_NAME = 64;

    /**
     * Confirmation words for "Delete all passkeys", valid in every
     * UI language; LOESCHEN for keyboards without umlauts.
     */
    private static final String[] RESET_WORDS = {"DELETE", "LÖSCHEN", "LOESCHEN"};

    private PasskeyText() {
    }

    /** True if {@code typed} is one of the reset words (case and outer spaces ignored). */
    public static boolean isResetWord(CharSequence typed) {
        if (typed == null) {
            return false;
        }
        String t = typed.toString().trim();
        for (String w : RESET_WORDS) {
            if (t.equalsIgnoreCase(w)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Removes control and format characters (including bidi overrides and
     * invisible characters with which a page could falsify the displayed
     * name), line separators and lone surrogates, collapses
     * whitespace and truncates to {@code max} code points. Empty or null
     * yields null.
     */
    public static String clean(String s, int max) {
        if (s == null || max <= 0) {
            return null;
        }
        StringBuilder sb = new StringBuilder(Math.min(s.length(), max * 2));
        int count = 0;
        boolean space = false;
        for (int i = 0; i < s.length() && count < max; ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            int type = Character.getType(cp);
            if (type == Character.CONTROL || type == Character.FORMAT
                    || type == Character.SURROGATE || type == Character.UNASSIGNED
                    || type == Character.PRIVATE_USE) {
                if (Character.isWhitespace(cp)) {
                    space = sb.length() > 0;
                }
                continue;
            }
            if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
                space = sb.length() > 0;
                continue;
            }
            if (space) {
                sb.append(' ');
                count++;
                space = false;
                if (count >= max) {
                    break;
                }
            }
            sb.appendCodePoint(cp);
            count++;
        }
        return sb.length() == 0 ? null : sb.toString();
    }
}
