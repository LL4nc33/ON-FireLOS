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

/**
 * Numbers as words, German and English: a neural voice reads "1.200", "14:30" or "1998"
 * by guessing, and often wrongly; written out it says them as a person would.
 */
final class NumberWords {

    private NumberWords() {
    }

    private static final String[] DE_ONES = {"null", "eins", "zwei", "drei", "vier", "fünf",
            "sechs", "sieben", "acht", "neun", "zehn", "elf", "zwölf", "dreizehn", "vierzehn",
            "fünfzehn", "sechzehn", "siebzehn", "achtzehn", "neunzehn"};
    private static final String[] DE_TENS = {"", "", "zwanzig", "dreißig", "vierzig",
            "fünfzig", "sechzig", "siebzig", "achtzig", "neunzig"};
    private static final String[] EN_ONES = {"zero", "one", "two", "three", "four", "five",
            "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen",
            "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"};
    private static final String[] EN_TENS = {"", "", "twenty", "thirty", "forty", "fifty",
            "sixty", "seventy", "eighty", "ninety"};

    /** 0 to 999,999 as words; larger ones digit by digit. */
    static String cardinal(long n, boolean german) {
        if (n < 0) {
            return (german ? "minus " : "minus ") + cardinal(-n, german);
        }
        if (n > 999_999) {
            return digits(Long.toString(n), german);
        }
        return german ? de(n) : en(n);
    }

    /** "0815" as "null acht eins fünf". */
    static String digits(String s, boolean german) {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                if (out.length() > 0) {
                    out.append(' ');
                }
                out.append(german ? DE_ONES[c - '0'] : EN_ONES[c - '0']);
            }
        }
        return out.toString();
    }

    /** A year: 1998 as "neunzehnhundertachtundneunzig" / "nineteen ninety-eight". */
    static String year(int y, boolean german) {
        if (y >= 1100 && y < 2000) {
            final int hi = y / 100;
            final int lo = y % 100;
            if (german) {
                return de(hi) + "hundert" + (lo == 0 ? "" : de(lo));
            }
            return en(hi) + " " + (lo == 0 ? "hundred" : lo < 10 ? "oh " + en(lo) : en(lo));
        }
        if (!german && y >= 2010 && y < 2100) {
            return "twenty " + en(y % 100);
        }
        return cardinal(y, german);
    }

    /** German ordinal stem: 3 "dritt", 20 "zwanzigst" (add "er", "en", "e"). */
    static String ordinalStem(int n) {
        switch (n) {
            case 1: return "erst";
            case 3: return "dritt";
            case 7: return "siebt";
            case 8: return "acht";
            default:
                return n < 20 ? de(n) + "t" : de(n) + "st";
        }
    }

    private static String de(long n) {
        if (n == 0) {
            return "null";
        }
        final long th = n / 1000;
        final long rest = n % 1000;
        final StringBuilder out = new StringBuilder();
        if (th > 0) {
            out.append(th == 1 ? "ein" : compound(de999(th))).append("tausend");
        }
        if (rest > 0) {
            out.append(de999(rest));
        }
        return out.toString();
    }

    /** Before "tausend" or "hundert", "eins" is "ein". */
    private static String compound(String w) {
        return w.endsWith("eins") ? w.substring(0, w.length() - 1) : w;
    }

    private static String de999(long n) {
        final long h = n / 100;
        final long r = n % 100;
        final StringBuilder out = new StringBuilder();
        if (h > 0) {
            out.append(h == 1 ? "ein" : DE_ONES[(int) h]).append("hundert");
        }
        if (r > 0) {
            if (r < 20) {
                out.append(DE_ONES[(int) r]);
            } else {
                final int u = (int) (r % 10);
                if (u > 0) {
                    out.append(u == 1 ? "ein" : DE_ONES[u]).append("und");
                }
                out.append(DE_TENS[(int) (r / 10)]);
            }
        }
        return out.toString();
    }

    private static String en(long n) {
        if (n == 0) {
            return "zero";
        }
        final long th = n / 1000;
        final long rest = n % 1000;
        final StringBuilder out = new StringBuilder();
        if (th > 0) {
            out.append(en999(th)).append(" thousand");
        }
        if (rest > 0) {
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(en999(rest));
        }
        return out.toString();
    }

    private static String en999(long n) {
        final long h = n / 100;
        final long r = n % 100;
        final StringBuilder out = new StringBuilder();
        if (h > 0) {
            out.append(EN_ONES[(int) h]).append(" hundred");
        }
        if (r > 0) {
            if (out.length() > 0) {
                out.append(" and ");
            }
            if (r < 20) {
                out.append(EN_ONES[(int) r]);
            } else {
                out.append(EN_TENS[(int) (r / 10)]);
                if (r % 10 > 0) {
                    out.append('-').append(EN_ONES[(int) (r % 10)]);
                }
            }
        }
        return out.toString();
    }
}
