/*
 * Copyright (C) 2026 ON-FireLOS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.onfirelos.ai;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Written text as it is said: "7°C" is "7 Grad", not "7 Grad Celsius" each time, "15,50 €"
 * is "15 Euro 50", "(gefühlt 5°C)" is a pause and not a bracket, "Mo–Sa" is "Montag bis
 * Samstag". Only the voice gets this; the screen keeps the written form.
 */
final class Spoken {

    private Spoken() {
    }

    private static final String[][] DAYS_DE = {{"Mo", "Montag"}, {"Di", "Dienstag"},
            {"Mi", "Mittwoch"}, {"Do", "Donnerstag"}, {"Fr", "Freitag"}, {"Sa", "Samstag"},
            {"So", "Sonntag"}};
    private static final Pattern DAY_RANGE = Pattern.compile(
            "\\b(Mo|Di|Mi|Do|Fr|Sa|So)\\.?\\s*[-–]\\s*(Mo|Di|Mi|Do|Fr|Sa|So)\\b\\.?");
    private static final Pattern MONEY = Pattern.compile(
            "(\\d+)(?:[,.](\\d{2}))?\\s*(?:€|EUR\\b|Euro\\b)|(?:€|EUR)\\s*(\\d+)(?:[,.](\\d{2}))?");

    static String say(String text) {
        final boolean german = german(text);
        String t = text;
        // Emoji are not read out ("heißes Getränk").
        t = t.replaceAll("[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{FE0F}\\x{200D}]", "");
        // Square brackets are not said at all; round ones are a pause.
        t = t.replace("[", "").replace("]", "");
        t = t.replaceAll("\\s*\\(([^()]{1,80})\\)", ", $1,");
        // "2026-12-24" is a date, not a range: written out before the dashes are read.
        t = replace(t, ISO_DATE, m -> {
            final int month = Integer.parseInt(m.group(2));
            if (month < 1 || month > 12) {
                return m.group();
            }
            return german ? Integer.parseInt(m.group(3)) + ". " + MONTHS_DE[month - 1] + " "
                    + m.group(1)
                    : MONTHS_EN[month - 1] + " " + Integer.parseInt(m.group(3)) + ", "
                    + m.group(1);
        });
        // Minus before a number, a range between two.
        t = t.replaceAll("(^|[\\s(,])[-−](\\d)", "$1" + (german ? "minus " : "minus ") + "$2");
        t = t.replaceAll("(\\d)\\s*[–-]\\s*(\\d)", "$1 " + (german ? "bis" : "to") + " $2");
        // Temperatures: the unit once is enough, and Celsius is understood.
        t = t.replaceAll("\\s*°\\s*[CF]\\b", german ? " Grad" : " degrees");
        t = t.replace("°", german ? " Grad" : " degrees");
        t = t.replaceAll("(?i)\\b(Grad|degrees) (Celsius|Fahrenheit)\\b", "$1");
        // Times without their leading nought: "09:00" is said "neun Uhr".
        t = t.replaceAll("\\b0(\\d):(\\d\\d)", "$1:$2");
        t = money(t, german);
        if (german) {
            t = t.replaceAll("(\\d)\\s*km/h", "$1 Kilometer pro Stunde")
                    .replaceAll("(\\d)\\s*km\\b", "$1 Kilometer")
                    .replaceAll("(\\d)\\s*kg\\b", "$1 Kilo")
                    .replaceAll("(\\d)\\s*mm\\b", "$1 Millimeter")
                    .replaceAll("(\\d)\\s*cm\\b", "$1 Zentimeter")
                    .replaceAll("\\bz\\.\\s?B\\.", "zum Beispiel")
                    .replaceAll("\\bca\\.", "circa")
                    .replaceAll("\\bbzw\\.", "beziehungsweise")
                    .replaceAll("\\busw\\.", "und so weiter")
                    .replaceAll("\\binkl\\.", "inklusive")
                    .replaceAll("\\bggf\\.", "gegebenenfalls")
                    .replaceAll("\\bd\\.\\s?h\\.", "das heißt")
                    .replaceAll("\\bu\\.\\s?a\\.", "unter anderem");
            t = days(t);
        } else {
            t = t.replaceAll("(\\d)\\s*km/h", "$1 kilometers per hour")
                    .replaceAll("(\\d)\\s*km\\b", "$1 kilometers")
                    .replaceAll("\\be\\.g\\.", "for example")
                    .replaceAll("\\bapprox\\.", "about");
        }
        t = numbers(t, german);
        // What the replacing left: doubled commas, a comma before the end.
        return t.replaceAll("\\s*,\\s*,", ",").replaceAll(",\\s*([.!?])", "$1")
                .replaceAll(",\\s*$", "").replaceAll("\\s+", " ").trim();
    }

    private static final Pattern GERMAN_WORDS = Pattern.compile(
            "(?iu)\\b(der|die|das|und|ist|nicht|mit|ein|eine|es|ich|du|heute|morgen|bis|uhr|grad"
            + "|laut|sind|wird|für|auf)\\b");
    private static final Pattern ENGLISH_WORDS = Pattern.compile(
            "(?i)\\b(the|and|is|not|with|a|an|it|you|today|tomorrow|to|of|are|will|for|on"
            + "|according|degrees)\\b");

    /** The answer's own language, so an English answer is read the English way. */
    static boolean german(String text) {
        final int de = count(GERMAN_WORDS, text);
        final int en = count(ENGLISH_WORDS, text);
        return de == en ? germanLocale() : de > en;
    }

    /** The tablet is set to German. */
    static boolean germanLocale() {
        return "de".equals(Locale.getDefault().getLanguage());
    }

    static int count(Pattern p, String text) {
        final Matcher m = p.matcher(text);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    /** "15,50 €" as "15 Euro 50", "20,00 €" as "20 Euro". */
    private static String money(String t, boolean german) {
        final Matcher m = MONEY.matcher(t);
        final StringBuffer out = new StringBuffer();
        while (m.find()) {
            final String whole = m.group(1) != null ? m.group(1) : m.group(3);
            final String cents = m.group(1) != null ? m.group(2) : m.group(4);
            final String said = whole + (german ? " Euro" : " euros")
                    + (cents == null || "00".equals(cents) ? ""
                    : " " + (cents.startsWith("0") ? cents.substring(1) : cents));
            m.appendReplacement(out, Matcher.quoteReplacement(said));
        }
        m.appendTail(out);
        return out.toString();
    }

    // ---------------------------------------------------------------- numbers as words

    private static final String[] MONTHS_DE = {"Januar", "Februar", "März", "April", "Mai",
            "Juni", "Juli", "August", "September", "Oktober", "November", "Dezember"};
    private static final String[] MONTHS_EN = {"January", "February", "March", "April", "May",
            "June", "July", "August", "September", "October", "November", "December"};
    private static final String MONTH_DE = "(Jan(?:uar)?|Feb(?:ruar)?|März|Mär|Apr(?:il)?|Mai"
            + "|Juni?|Juli?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Okt(?:ober)?|Nov(?:ember)?"
            + "|Dez(?:ember)?)";
    private static final Pattern ISO_DATE = Pattern.compile(
            "\\b(\\d{4})-(\\d{2})-(\\d{2})\\b");
    private static final Pattern DE_DATE = Pattern.compile(
            "\\b(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4})?(?![\\d.])");
    private static final Pattern ORDINAL_MONTH = Pattern.compile(
            "(?i)(\\b(?:am|vom|zum|bis zum|seit dem|ab dem|den|dem|der|die|das)\\s+)?\\b"
            + "(\\d{1,2})\\.\\s+"
            + MONTH_DE + "\\b");
    private static final Pattern TIME = Pattern.compile("\\b(\\d{1,2}):(\\d{2})\\b(\\s*Uhr)?");
    private static final Pattern VERSION = Pattern.compile("\\b(\\d+)\\.(\\d+)\\.(\\d+)\\b");
    private static final Pattern NUMBER = Pattern.compile(
            "(?<![\\p{L}\\d])(\\d+)(?:([.,])(\\d+))?(?![\\d\\p{L}])");
    private static final Pattern ONE_BEFORE_NOUN = Pattern.compile(
            "(?<![\\d.,])\\b1 (\\p{Lu}\\p{L}*)");

    /**
     * Every number as words: dates and times first (their dots and colons mean something),
     * then percent, thousands, decimals, years and the rest.
     */
    static String numbers(String text, boolean german) {
        String t = text;
        if (german) {
            // "1.12.2026" as "1. Dezember 2026".
            t = replace(t, DE_DATE, m -> {
                final int month = Integer.parseInt(m.group(2));
                final int day = Integer.parseInt(m.group(1));
                if (month < 1 || month > 12 || day < 1 || day > 31) {
                    return m.group();
                }
                return day + ". " + MONTHS_DE[month - 1]
                        + (m.group(3) != null ? " " + m.group(3) : "");
            });
            // "am 3. Dezember" as "am dritten Dezember", "der 3. Dezember" as "der dritte
            // Dezember", a bare "3. Dezember" as "dritter Dezember".
            t = replace(t, ORDINAL_MONTH, m -> {
                final int day = Integer.parseInt(m.group(2));
                if (day < 1 || day > 31) {
                    return m.group();
                }
                final String lead = m.group(1) == null ? "" : m.group(1);
                final String ending = lead.isEmpty() ? "er "
                        : lead.trim().matches("(?i)der|die|das") ? "e " : "en ";
                return lead + NumberWords.ordinalStem(day) + ending + m.group(3);
            });
        }
        // Times: "14:30" as "vierzehn Uhr dreißig", "9:00" as "neun Uhr".
        t = replace(t, TIME, m -> {
            final int h = Integer.parseInt(m.group(1));
            final int min = Integer.parseInt(m.group(2));
            if (h > 24 || min > 59) {
                return m.group();
            }
            if (german) {
                return NumberWords.cardinal(h, true).replace("eins", "ein") + " Uhr"
                        + (min == 0 ? "" : " " + NumberWords.cardinal(min, true));
            }
            return NumberWords.cardinal(h, false) + (min == 0 ? " o'clock"
                    : min < 10 ? " oh " + NumberWords.cardinal(min, false)
                    : " " + NumberWords.cardinal(min, false));
        });
        // "1 Grad", "1 Stunde": "ein Grad", "eine Stunde", not "eins". Most nouns ending
        // in -e are feminine; close enough to sound right far more often than "eins".
        if (german) {
            t = replace(t, ONE_BEFORE_NOUN, m -> (m.group(1).endsWith("e") ? "eine " : "ein ")
                    + m.group(1));
        }
        // Versions: "1.2.3" as "1 Punkt 2 Punkt 3".
        t = replace(t, VERSION, m -> m.group(1) + (german ? " Punkt " : " point ") + m.group(2)
                + (german ? " Punkt " : " point ") + m.group(3));
        t = t.replaceAll("(\\d)\\s*%", german ? "$1 Prozent" : "$1 percent");
        final String said = t;
        return replace(said, NUMBER, m -> number(m.group(1), m.group(2), m.group(3), german,
                said, m.start(), m.end()));
    }

    /** One number as written: whole part, separator and the digits after it (or nulls). */
    private static String number(String whole, String sep, String part, boolean german,
                                 String text, int start, int end) {
        if (sep != null) {
            // Thousands: "1.200" in German, "1,200" in English (three digits after).
            final boolean thousands = part.length() == 3 && whole.length() <= 3
                    && (german ? sep.equals(".") : sep.equals(","));
            if (thousands) {
                return NumberWords.cardinal(Long.parseLong(whole + part), german);
            }
            // A decimal: "3,5" / "3.5".
            if (german ? sep.equals(",") : sep.equals(".")) {
                return NumberWords.cardinal(Long.parseLong(whole), german)
                        + (german ? " Komma " : " point ") + NumberWords.digits(part, german);
            }
            // Anything else ("3.5" in German, "3,5" in English): both halves on their own.
            return word(whole, german, text, start) + (sep.equals(",") ? ", " : ". ")
                    + word(part, german, text, end);
        }
        return word(whole, german, text, start);
    }

    private static String word(String digits, boolean german, String text, int at) {
        // A code, a phone number: digit by digit.
        if (digits.length() > 6 || (digits.length() > 1 && digits.startsWith("0"))) {
            return NumberWords.digits(digits, german);
        }
        final int n = Integer.parseInt(digits);
        // A year where one would say one: "1998", "im Jahr 2025".
        if (digits.length() == 4 && n >= 1100 && n < 2100) {
            return NumberWords.year(n, german);
        }
        return NumberWords.cardinal(n, german);
    }

    private interface Said {
        String of(Matcher m);
    }

    private static String replace(String t, Pattern p, Said said) {
        final Matcher m = p.matcher(t);
        final StringBuffer out = new StringBuffer();
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(said.of(m)));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** "Mo–Sa" as "Montag bis Samstag". */
    private static String days(String t) {
        final Matcher m = DAY_RANGE.matcher(t);
        final StringBuffer out = new StringBuffer();
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(day(m.group(1)) + " bis "
                    + day(m.group(2))));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String day(String shortName) {
        for (String[] d : DAYS_DE) {
            if (d[0].equals(shortName)) {
                return d[1];
            }
        }
        return shortName;
    }
}
