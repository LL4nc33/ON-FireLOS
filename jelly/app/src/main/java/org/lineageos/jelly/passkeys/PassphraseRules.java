package org.lineageos.jelly.passkeys;

import java.text.Normalizer;

/**
 * Rules for the passkey passphrase: at least 12 characters (Unicode code points),
 * at least 16 if it consists only of digits. Counting is done after Unicode NFC,
 * the same normalization as when deriving the key ({@link Vault}):
 * otherwise, e.g., combining accents would count twice.
 *
 * <p>Why so long: this tablet's boot chain is open by design (the
 * BootROM exploit with which ON-FireLOS is installed). Someone who has the tablet and
 * this tool may be able to reach the keys in the TEE and then guesses
 * off the device at GPU speed against PBKDF2; then only the length of the passphrase protects.
 */
public final class PassphraseRules {
    public static final int OK = 0;
    public static final int TOO_SHORT = 1;
    public static final int DIGITS_TOO_SHORT = 2;

    static final int MIN_LENGTH = 12;
    static final int MIN_DIGITS = 16;

    private PassphraseRules() {
    }

    public static int check(CharSequence pass) {
        if (pass == null) {
            return TOO_SHORT;
        }
        if (!Normalizer.isNormalized(pass, Normalizer.Form.NFC)) {
            pass = Normalizer.normalize(pass, Normalizer.Form.NFC);
        }
        int count = 0;
        boolean allDigits = true;
        for (int i = 0; i < pass.length(); ) {
            int cp = Character.codePointAt(pass, i);
            i += Character.charCount(cp);
            count++;
            if (!Character.isDigit(cp)) {
                allDigits = false;
            }
        }
        if (count < MIN_LENGTH) {
            return TOO_SHORT;
        }
        if (allDigits && count < MIN_DIGITS) {
            return DIGITS_TOO_SHORT;
        }
        return OK;
    }
}
