package org.lineageos.jelly.passkeys;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/** rpId check against the real, bundled Public Suffix List. */
public final class RpIdTest {
    private static final String PSL = "app/src/main/res/raw/public_suffix_list.dat";

    public static void main(String[] args) throws Exception {
        PublicSuffix psl;
        try (InputStream in = new FileInputStream(PSL)) {
            psl = PublicSuffix.load(in);
        }

        // Requirements from the blueprint
        T.check(RpId.allowed("example.com", "login.example.com", psl), "subdomain may use parent rpId");
        T.check(RpId.allowed("login.example.com", "login.example.com", psl), "same host");
        T.check(!RpId.allowed("example.com", "example.com.evil.com", psl), "foreign domain with prefix");
        T.check(!RpId.allowed("com", "example.com", psl), "TLD as rpId");
        T.check(!RpId.allowed("co.uk", "a.co.uk", psl), "ICANN suffix co.uk");
        T.check(!RpId.allowed("github.io", "a.github.io", psl), "PRIVATE suffix github.io");
        T.check(RpId.allowed("a.github.io", "a.github.io", psl), "own github.io page");
        T.check(RpId.allowed("EXAMPLE.com.", "login.example.com", psl), "upper case and trailing dot");
        T.check(!RpId.allowed("", "example.com", psl), "empty rpId");
        T.check(RpId.allowed("xn--bcher-kva.example", "xn--bcher-kva.example", psl), "punycode host");
        T.check(!RpId.allowed("ample.com", "example.com", psl), "label boundary");

        // normalize
        T.eq("example.com", RpId.normalize("Example.COM."), "normalize: lower case, one dot removed");
        T.eq(null, RpId.normalize("example.com.."), "normalize: two trailing dots");
        T.eq(null, RpId.normalize(""), "normalize: empty");
        T.eq(null, RpId.normalize(null), "normalize: null");
        T.eq(null, RpId.normalize("."), "normalize: dot only");
        T.eq(null, RpId.normalize("a..b"), "normalize: empty label");
        T.eq(null, RpId.normalize(".example.com"), "normalize: leading dot");
        T.eq(null, RpId.normalize("bücher.example"), "normalize: non-ASCII");
        T.eq(null, RpId.normalize("192.168.1.10"), "normalize: IPv4");
        T.eq(null, RpId.normalize("10.0.0.1."), "normalize: IPv4 with dot");
        T.eq(null, RpId.normalize("::1"), "normalize: IPv6");
        T.eq(null, RpId.normalize("[::1]"), "normalize: IPv6 in brackets");
        T.eq(null, RpId.normalize("example.com:443"), "normalize: Port");
        T.eq("1.example.com", RpId.normalize("1.example.com"), "normalize: digit label is not an IP");

        // further allowed cases
        T.check(!RpId.allowed("example.com", "", psl), "empty host");
        T.check(!RpId.allowed("example.com", null, psl), "Host null");
        T.check(!RpId.allowed(null, "example.com", psl), "rpId null");
        T.check(!RpId.allowed("login.example.com", "example.com", psl), "rpId below the host");
        T.check(!RpId.allowed("localhost", "localhost", psl), "single label (rule *)");
        T.check(!RpId.allowed("1.1", "1.1.1.1", psl), "IP host");
        T.check(!RpId.allowed(".com", "example.com", psl), "rpId with leading dot");
        T.check(RpId.allowed("a.b.example.co.uk", "x.a.b.example.co.uk", psl), "deep subdomain under co.uk");
        T.check(RpId.allowed("example.co.uk", "x.a.b.example.co.uk", psl), "registrable domain under co.uk");

        // isPublicSuffix: default rule, wildcard, exception, IDN
        T.check(psl.isPublicSuffix("com"), "com");
        T.check(psl.isPublicSuffix("unbekannttld"), "implicit rule *");
        T.check(!psl.isPublicSuffix("example.com"), "example.com");
        T.check(psl.isPublicSuffix("co.uk"), "co.uk");
        T.check(psl.isPublicSuffix("github.io"), "github.io (PRIVATE)");
        T.check(!psl.isPublicSuffix("a.github.io"), "a.github.io");
        T.check(psl.isPublicSuffix("foo.ck"), "Wildcard *.ck");
        T.check(!psl.isPublicSuffix("www.ck"), "exception !www.ck");
        T.check(!psl.isPublicSuffix("a.foo.ck"), "registrable under wildcard");
        T.check(psl.isPublicSuffix("foo.kawasaki.jp"), "Wildcard *.kawasaki.jp");
        T.check(!psl.isPublicSuffix("city.kawasaki.jp"), "exception !city.kawasaki.jp");
        T.check(psl.isPublicSuffix("xn--55qx5d.cn"), "IDN rule as punycode (公司.cn)");
        T.check(psl.isPublicSuffix("xn--p1ai"), "IDN TLD as punycode (рф)");
        T.check(psl.isPublicSuffix("CO.UK."), "upper case and trailing dot");
        T.check(psl.isPublicSuffix(""), "empty counts as suffix (safe)");
        T.check(psl.isPublicSuffix(null), "null counts as suffix (safe)");

        // List loads completely: every rule line is a rule, nothing skipped
        T.eq(countRuleLines(PSL), psl.size(), "bundled list without skipped rules");

        // Rule that cannot be converted: load aborts instead of silently skipping
        T.check(loadFails("com\nbad..rule\n"), "empty label in a rule");
        T.check(loadFails("com\n*.\n"), "wildcard without label");
        T.check(loadFails("!.\n"), "exception without label");
        T.check(!loadFails("// Kommentar\n\ncom\n!www.ck\n*.ck\n"), "valid mini list");

        T.done();
    }

    private static boolean loadFails(String list) {
        try {
            PublicSuffix.load(new ByteArrayInputStream(list.getBytes(StandardCharsets.UTF_8)));
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    /** Counts unique rules as the PSL defines them (first token, without comments). */
    private static int countRuleLines(String path) throws IOException {
        Set<String> seen = new HashSet<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(path), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("//")) {
                    continue;
                }
                seen.add(line.split("\\s+")[0]);
            }
        }
        return seen.size();
    }
}
