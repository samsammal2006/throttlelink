package com.throttlelink.link;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

import com.throttlelink.link.LinkExceptions.InvalidUrlException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class UrlValidatorTest {

    private final UrlValidator validator = new UrlValidator(2048);

    private static final String[] ACCEPTED = {
            "https://example.com",
            "http://example.com/path?q=1&r=2#frag",
            "https://sub.example.co.uk:8443/a/b",
            "HTTPS://EXAMPLE.COM/Path",
            "https://example.com./",
            "https://xn--bcher-kva.example/",
            "https://93.184.216.34/",
            "https://8.8.8.8:443/dns",
            "http://[2606:4700:4700::1111]/",
            "https://172.15.0.1/",     // just outside 172.16.0.0/12
            "https://172.32.0.1/",     // just outside 172.16.0.0/12
            "https://100.63.255.255/", // just outside 100.64.0.0/10
            "https://100.128.0.1/",    // just outside 100.64.0.0/10
            "https://example.com/a%20b",
    };

    private static final String[] REJECTED = {
            // not usable URLs
            "", "   ", "not a url", "example.com", "//example.com", "http://", "http:///path", "https://:80",
            // wrong schemes
            "ftp://example.com", "javascript:alert(1)", "data:text/html,<script>alert(1)</script>",
            "file:///etc/passwd", "gopher://example.com", "mailto:a@example.com", "http:example.com",
            // whitespace / control characters / backslash tricks
            "http://exa mple.com", "http://example.com/a b", "http://exa\nmple.com", "http://example.com/\u0000",
            "http://example.com\\@127.0.0.1/",
            // credentials
            "http://user:pass@example.com", "http://example.com@127.0.0.1", "http://admin@example.com/",
            // ports
            "http://example.com:0/", "http://example.com:70000/",
            // localhost and internal names
            "http://localhost", "http://LOCALHOST:8080/", "http://localhost./", "http://foo.localhost/",
            "http://printer.local/", "http://metadata.google.internal/", "http://host.localdomain/",
            "http://router.home.arpa/", "http://intranet/", "http://example/",
            // IPv4 private / loopback / reserved
            "http://127.0.0.1", "http://127.255.255.254/", "http://0.0.0.0", "http://0.1.2.3",
            "http://10.0.0.1", "http://10.255.255.255",
            "http://172.16.0.1", "http://172.31.255.255",
            "http://192.168.0.1", "http://192.168.255.255",
            "http://169.254.169.254/latest/meta-data/", "http://169.254.0.1",
            "http://100.64.0.1", "http://100.127.255.255",
            "http://192.0.0.1", "http://192.0.2.1", "http://198.18.0.1", "http://198.19.255.255",
            "http://198.51.100.7", "http://203.0.113.9", "http://192.88.99.1",
            "http://224.0.0.1", "http://239.255.255.255", "http://240.0.0.1", "http://255.255.255.255",
            // IPv4 in other notations
            "http://127.1", "http://127.0.1", "http://2130706433", "http://0x7f000001", "http://0x7f.0.0.1",
            "http://0177.0.0.1", "http://0177.0.0.01", "http://017700000001", "http://0x7f.1", "http://10.1",
            "http://3232235521",                               // 192.168.0.1
            "http://2852039166",                               // 169.254.169.254
            // malformed numeric hosts
            "http://256.256.256.256", "http://1.2.3.4.5", "http://999999999999", "http://0x", "http://09.1.1.1",
            // IPv6
            "http://[::1]/", "http://[::]/", "http://[0:0:0:0:0:0:0:1]/", "http://[::ffff:127.0.0.1]/",
            "http://[::ffff:7f00:1]/", "http://[::ffff:10.0.0.1]/", "http://[::ffff:a9fe:a9fe]/",
            "http://[fe80::1]/", "http://[febf::1]/", "http://[fc00::1]/", "http://[fd12:3456:789a::1]/",
            "http://[fec0::1]/", "http://[ff02::1]/", "http://[64:ff9b::7f00:1]/", "http://[64:ff9b::a00:1]/",
            "http://[64:ff9b:1::1]/", "http://[2002:7f00:1::]/", "http://[2002:c0a8:1::1]/", "http://[2001::1]/",
            "http://[2001:db8::1]/", "http://[100::1]/", "http://[::127.0.0.1]/", "http://[1:2:3]/",
            "http://[1::2::3]/", "http://[zzzz::1]/", "http://[fe80::1%25eth0]/",
            // non-ASCII hosts must be given as punycode
            "http://bücher.example/", "http://１２７.0.0.1/",
    };

    @Test
    @DisplayName("accepts ordinary public http(s) URLs")
    void acceptsPublicUrls() {
        List<String> failures = new ArrayList<>();
        for (String url : ACCEPTED) {
            try {
                validator.validate(url);
            } catch (InvalidUrlException e) {
                failures.add(url + "  ->  " + e.getMessage());
            }
        }
        assertTrue(failures.isEmpty(), "wrongly rejected:\n" + String.join("\n", failures));
    }

    @Test
    @DisplayName("rejects bad syntax, wrong schemes, credentials, localhost, private ranges and IP tricks")
    void rejectsUnsafeUrls() {
        List<String> failures = new ArrayList<>();
        for (String url : REJECTED) {
            try {
                String accepted = validator.validate(url);
                failures.add(url + "  ->  accepted as " + accepted);
            } catch (InvalidUrlException expected) {
                // good
            }
        }
        assertTrue(failures.isEmpty(), "wrongly accepted:\n" + String.join("\n", failures));
    }

    @Test
    @DisplayName("null input is rejected")
    void nullInput() {
        try {
            validator.validate(null);
            throw new AssertionError("expected InvalidUrlException");
        } catch (InvalidUrlException expected) {
            assertEquals("url is required", expected.getMessage());
        }
    }

    @Test
    @DisplayName("over-long URLs are rejected")
    void tooLong() {
        String longUrl = "https://example.com/" + "a".repeat(2100);
        try {
            validator.validate(longUrl);
            throw new AssertionError("expected InvalidUrlException");
        } catch (InvalidUrlException expected) {
            assertTrue(expected.getMessage().contains("too long"), expected.getMessage());
        }
        validator.validate("https://example.com/" + "a".repeat(100)); // still fine
    }

    @Test
    @DisplayName("returns a trimmed, ASCII-only URL that is safe for a Location header")
    void normalisesOutput() {
        assertEquals("https://example.com/path", validator.validate("  https://example.com/path \n"));
        String encoded = validator.validate("https://example.com/café?x=ü");
        assertEquals("https://example.com/caf%C3%A9?x=%C3%BC", encoded);
        for (char c : encoded.toCharArray()) {
            assertTrue(c > 0x20 && c < 0x7f, "non-ASCII or control character in output");
        }
    }

    @Test
    @DisplayName("IPv4 parser understands decimal, hex, octal and short forms")
    void legacyIpv4Parsing() {
        assertEquals("127.0.0.1", ipv4("127.0.0.1"));
        assertEquals("127.0.0.1", ipv4("127.1"));
        assertEquals("127.0.0.1", ipv4("2130706433"));
        assertEquals("127.0.0.1", ipv4("0x7f000001"));
        assertEquals("127.0.0.1", ipv4("0x7f.0.0.1"));
        assertEquals("127.0.0.1", ipv4("0177.0.0.1"));
        assertEquals("192.168.0.1", ipv4("3232235521"));
        assertEquals("10.0.0.1", ipv4("10.1"));
        assertEquals("0.0.0.0", ipv4("0"));
    }

    private static String ipv4(String text) {
        byte[] b = UrlValidator.parseLegacyIpv4(text.split("\\.", -1));
        return (b[0] & 0xff) + "." + (b[1] & 0xff) + "." + (b[2] & 0xff) + "." + (b[3] & 0xff);
    }

    @Test
    @DisplayName("the default validator never touches DNS")
    void defaultDoesNotResolve() {
        UrlValidator v = new UrlValidator(2048, false, host -> {
            throw new AssertionError("resolver must not be called when resolveDns=false, host=" + host);
        });
        v.validate("https://anything.example.com/");
    }

    @Test
    @DisplayName("with DNS checks on, hosts resolving to private space or not resolving at all are rejected")
    void dnsChecks() throws UnknownHostException {
        UrlValidator v = new UrlValidator(2048, true, host -> switch (host) {
            case "evil.example.com" -> new InetAddress[]{InetAddress.getByAddress(new byte[]{127, 0, 0, 1})};
            case "mixed.example.com" -> new InetAddress[]{
                    InetAddress.getByAddress(new byte[]{(byte) 93, (byte) 184, (byte) 216, 34}),
                    InetAddress.getByAddress(new byte[]{10, 0, 0, 5})};
            case "good.example.com" -> new InetAddress[]{
                    InetAddress.getByAddress(new byte[]{(byte) 93, (byte) 184, (byte) 216, 34})};
            default -> throw new UnknownHostException(host);
        });
        v.validate("https://good.example.com/");
        for (String bad : new String[]{"https://evil.example.com/", "https://mixed.example.com/",
                "https://nonexistent.example.com/"}) {
            try {
                v.validate(bad);
                throw new AssertionError("should have been rejected: " + bad);
            } catch (InvalidUrlException expected) {
                // good
            }
        }
    }
}
