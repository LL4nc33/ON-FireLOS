package org.lineageos.jelly.passkeys;

public final class RulesTest {
    private RulesTest() {
    }

    public static void main(String[] args) {
        // Passphrase rules: at least 12 characters, digit-only sequences at least 16.
        T.eq(PassphraseRules.TOO_SHORT, PassphraseRules.check("12345678901"), "11 digits too short");
        T.eq(PassphraseRules.DIGITS_TOO_SHORT, PassphraseRules.check("123456789012"), "12 digits");
        T.eq(PassphraseRules.DIGITS_TOO_SHORT, PassphraseRules.check("123456789012345"),
                "15 digits");
        T.eq(PassphraseRules.OK, PassphraseRules.check("1234567890123456"), "16 digits ok");
        T.eq(PassphraseRules.OK, PassphraseRules.check("abcdefghijkl"), "12 letters ok");
        T.eq(PassphraseRules.TOO_SHORT, PassphraseRules.check("abcdefghijk"), "11 letters");
        T.eq(PassphraseRules.TOO_SHORT, PassphraseRules.check("abcdefgh"), "8 letters now too short");
        T.eq(PassphraseRules.OK, PassphraseRules.check("12345678901a"), "digits plus letter ok");
        T.eq(PassphraseRules.TOO_SHORT, PassphraseRules.check(""), "empty");
        T.eq(PassphraseRules.TOO_SHORT, PassphraseRules.check(null), "null");
        // Characters count as code points: 11 emoji (22 chars) are too short.
        StringBuilder emoji = new StringBuilder();
        for (int i = 0; i < 11; i++) {
            emoji.appendCodePoint(0x1F600);
        }
        T.eq(PassphraseRules.TOO_SHORT, PassphraseRules.check(emoji), "11 code points");
        emoji.appendCodePoint(0x1F600);
        T.eq(PassphraseRules.OK, PassphraseRules.check(emoji), "12 code points");
        // Non-ASCII digits (Arabic-Indic) also count as digits.
        StringBuilder arabic = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            arabic.append('١');
        }
        T.eq(PassphraseRules.DIGITS_TOO_SHORT, PassphraseRules.check(arabic), "unicode digits");
        T.eq(PassphraseRules.OK, PassphraseRules.check(new StringBuilder("passwort-lang")),
                "CharSequence accepted");
        // Counting is done after NFC, as when deriving the key (Vault.nfc):
        // 10 letters + e with a combining accent are 12 code points, 11 after NFC.
        T.eq(PassphraseRules.TOO_SHORT, PassphraseRules.check("abcdefghije\u0301"),
                "counted after NFC: combining accent merges");
        T.eq(PassphraseRules.OK, PassphraseRules.check("abcdefghijke\u0301"),
                "counted after NFC: 12 after merging");
        // U+0958 is excluded from composition: NFC decomposes it into 2 code points.
        StringBuilder qa = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            qa.append('\u0958');
        }
        T.eq(PassphraseRules.OK, PassphraseRules.check(qa), "counted after NFC: 6 become 12");

        // Lockout: from 5 failed attempts on 30 s * 2^(n-5), at most 1 h; monotonic clock.
        final int boot = 7;
        final long e = 5_000_000L;
        Lockout.Clock at = new Lockout.Clock(boot, e);
        T.eq(0L, Lockout.waitMillis(0, boot, e, at), "0 failures");
        T.eq(0L, Lockout.waitMillis(4, boot, e, at), "4 failures");
        T.eq(30_000L, Lockout.waitMillis(5, boot, e, at), "5 just failed");
        T.eq(60_000L, Lockout.waitMillis(6, boot, e, at), "6 just failed");
        T.eq(1_920_000L, Lockout.waitMillis(11, boot, e, at), "11 just failed");
        T.eq(3_600_000L, Lockout.waitMillis(12, boot, e, at), "12 capped");
        T.eq(0L, Lockout.waitMillis(5, boot, e, new Lockout.Clock(boot, e + 31_000L)),
                "5 with 31 s passed");
        T.eq(0L, Lockout.waitMillis(5, boot, e, new Lockout.Clock(boot, e + 30_000L)),
                "5 with exactly 30 s passed");
        T.eq(20_000L, Lockout.waitMillis(5, boot, e, new Lockout.Clock(boot, e + 10_000L)),
                "5 with 10 s passed");
        T.eq(3_599_000L, Lockout.waitMillis(40, boot, e, new Lockout.Clock(boot, e + 1_000L)),
                "40 capped, 1 s passed");
        // Overflow: huge counters stay at the upper limit.
        T.eq(3_600_000L, Lockout.waitMillis(64, boot, e, at), "64 no overflow");
        T.eq(3_600_000L, Lockout.waitMillis(69, boot, e, at), "69 no overflow");
        T.eq(3_600_000L, Lockout.waitMillis(Integer.MAX_VALUE, boot, e, at),
                "MAX_VALUE no overflow");
        T.eq(0L, Lockout.waitMillis(Integer.MIN_VALUE, boot, e, at), "negative failures");
        // Reboot (different ID): full wait time from now, even if the time fits.
        T.eq(30_000L, Lockout.waitMillis(5, boot, e, new Lockout.Clock(boot + 1, e + 99_000L)),
                "other boot: full wait");
        T.check(Lockout.needsAnchor(5, boot, e, new Lockout.Clock(boot + 1, e + 99_000L)),
                "other boot: re-anchor");
        // Monotonic clock lower than at the failure (reboot without ID): full wait time.
        T.eq(3_600_000L, Lockout.waitMillis(20, boot, e, new Lockout.Clock(boot, 10L)),
                "elapsed went back: full wait");
        T.check(Lockout.needsAnchor(20, boot, e, new Lockout.Clock(boot, 10L)),
                "elapsed went back: re-anchor");
        T.check(!Lockout.needsAnchor(5, boot, e, new Lockout.Clock(boot, e + 1L)),
                "same boot: no re-anchor");
        T.check(!Lockout.needsAnchor(4, boot, e, new Lockout.Clock(boot + 1, 0L)),
                "no lockout: no re-anchor");
        // Extreme time values must not overflow.
        T.eq(0L, Lockout.waitMillis(5, boot, Long.MIN_VALUE, new Lockout.Clock(boot, Long.MAX_VALUE)),
                "huge elapsed");
        // Boot ID unknown (BOOT_COUNT missing, -1): counts as a different boot,
        // so full wait time from now - even if both sides are -1.
        final int unknown = Lockout.UNKNOWN_BOOT;
        T.eq(-1, unknown, "unknown boot is -1");
        T.eq(30_000L, Lockout.waitMillis(5, unknown, e, new Lockout.Clock(unknown, e + 99_000L)),
                "unknown boot: full wait");
        T.check(Lockout.needsAnchor(5, unknown, e, new Lockout.Clock(unknown, e + 99_000L)),
                "unknown boot: re-anchor");
        T.eq(30_000L, Lockout.waitMillis(5, boot, e, new Lockout.Clock(unknown, e + 99_000L)),
                "known failure, unknown now: full wait");
        T.eq(30_000L, Lockout.waitMillis(5, unknown, e, new Lockout.Clock(boot, e + 99_000L)),
                "unknown failure, known now: full wait");
        // The new anchor for an unknown ID is specially marked, so that
        // the wait time runs down from there and does not start over on every query.
        final int anchored = Lockout.anchorBoot(new Lockout.Clock(unknown, e));
        T.check(anchored != unknown, "unknown anchor is marked");
        T.eq(boot, Lockout.anchorBoot(new Lockout.Clock(boot, e)), "known anchor is the boot");
        T.check(!Lockout.needsAnchor(5, anchored, e, new Lockout.Clock(unknown, e + 10_000L)),
                "marked anchor: no re-anchor");
        T.eq(20_000L, Lockout.waitMillis(5, anchored, e, new Lockout.Clock(unknown, e + 10_000L)),
                "marked anchor: runs down");
        T.eq(0L, Lockout.waitMillis(5, anchored, e, new Lockout.Clock(unknown, e + 30_000L)),
                "marked anchor: ends");
        T.eq(30_000L, Lockout.waitMillis(5, anchored, e, new Lockout.Clock(unknown, 10L)),
                "marked anchor, elapsed went back: full wait");
        T.eq(30_000L, Lockout.waitMillis(5, anchored, e, new Lockout.Clock(boot, e + 99_000L)),
                "marked anchor, known boot now: full wait");

        // Dialog trap: 3 s pause after every close, after 3 refusals it is over
        // until the next page; the pause also applies across a reload.
        RefusalGate g = new RefusalGate();
        long t = 100_000L;
        T.check(!g.blocked(t), "gate open at first");
        g.refused(t);
        T.check(g.blocked(t + 1L), "blocked right after a cancel");
        T.check(g.blocked(t + 2_999L), "blocked 2.999 s after a cancel");
        T.check(!g.blocked(t + 3_000L), "open 3 s after a cancel");
        g.refused(t + 10_000L);
        T.check(!g.blocked(t + 13_000L), "open after the 2nd pause");
        g.refused(t + 20_000L);
        T.check(g.blocked(t + 23_000L), "3 refusals: blocked after the pause");
        T.check(g.blocked(t + 9_000_000L), "3 refusals: blocked for good");
        g.newDocument();
        T.check(!g.blocked(t + 23_001L), "new document: open again");
        g.refused(t + 30_000L);
        g.newDocument();
        T.check(g.blocked(t + 30_500L), "pause survives a reload");
        T.check(!g.blocked(t + 33_000L), "open once the pause is over");
        T.check(g.blocked(t + 29_000L), "clock before the last refusal: blocked");
        // Closed by the system (window gone, activity finished): no refusal.
        RefusalGate gs = new RefusalGate();
        for (int i = 0; i < 5; i++) {
            gs.closed(t + i, false);
        }
        T.check(!gs.blocked(t + 10L), "closed by the system: no pause, no count");
        gs.closed(t + 20L, true);
        T.check(gs.blocked(t + 21L), "closed by the user: pause");
        gs.closed(t + 5_000L, true);
        gs.closed(t + 10_000L, true);
        T.check(gs.blocked(t + 9_000_000L), "3 user closes: blocked for good");

        // Names from the page: no control/format characters, truncated by code points.
        T.eq("mustermann", PasskeyText.clean("mustermann", 64), "plain name");
        T.eq(null, PasskeyText.clean(null, 64), "null name");
        T.eq(null, PasskeyText.clean(" \t\n", 64), "blank name");
        T.eq("ab", PasskeyText.clean("a‮b", 64), "bidi override removed");
        T.eq("ab", PasskeyText.clean("a​b\u0000", 64), "zero width and NUL removed");
        T.eq("a b", PasskeyText.clean("  a \n\n b  ", 64), "whitespace collapsed");
        T.eq("abc", PasskeyText.clean("abcdef", 3), "truncated");
        StringBuilder em = new StringBuilder();
        em.appendCodePoint(0x1F600).appendCodePoint(0x1F600);
        String one = new StringBuilder().appendCodePoint(0x1F600).toString();
        T.eq(one, PasskeyText.clean(em.toString(), 1), "no split surrogate pair");
        T.eq("a", PasskeyText.clean("a\uD800", 64), "lone surrogate removed");
        T.eq("Erika Ä", PasskeyText.clean("Erika Ä", 64), "umlaut kept");

        // Confirmation word for "Delete all passkeys": in every language
        T.check(PasskeyText.isResetWord("DELETE"), "reset word DELETE");
        T.check(PasskeyText.isResetWord("delete"), "reset word delete");
        T.check(PasskeyText.isResetWord("LÖSCHEN"), "reset word LÖSCHEN");
        T.check(PasskeyText.isResetWord("löschen"), "reset word löschen");
        T.check(PasskeyText.isResetWord("Loeschen"), "reset word Loeschen");
        T.check(PasskeyText.isResetWord(" LOESCHEN "), "reset word trimmed");
        T.check(!PasskeyText.isResetWord("LOSCHEN"), "reset word without umlaut or e");
        T.check(!PasskeyText.isResetWord("DELETE ALL"), "reset word plus more");
        T.check(!PasskeyText.isResetWord(""), "reset word empty");
        T.check(!PasskeyText.isResetWord(null), "reset word null");

        T.done();
    }
}
