package com.throttlelink.link;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import com.throttlelink.link.LinkExceptions.InvalidUrlException;

/**
 * Validates user supplied target URLs.
 *
 * <p>Rules: http/https only; no credentials in the URL; no whitespace or control characters; a well formed host;
 * and the host must not point at loopback, private, link-local, multicast, reserved or otherwise non-public space.
 *
 * <p>The server never fetches the target, so this is abuse prevention (nobody should be able to mint trusted-looking
 * short links to internal addresses, cloud metadata endpoints, ...) and defence in depth for any future component that
 * does fetch links (link previews, safety scanners). IP literals are parsed by hand - in every notation browsers
 * accept (decimal, hex, octal, short forms, IPv4-mapped IPv6) - and never passed to a resolver.
 *
 * <p>Hostnames are checked against a deny-list of internal suffixes. Optionally ({@code resolveDns}) they are also
 * resolved and every returned address checked. That is off by default: it adds latency, needs DNS in the sandbox and
 * is inherently racy (DNS rebinding) - see the README.
 */
public final class UrlValidator {

    /** Resolves a hostname to addresses. A seam so tests do not need real DNS. */
    @FunctionalInterface
    public interface HostResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private static final Pattern NUMERIC_LABEL = Pattern.compile("^(0[xX][0-9a-fA-F]*|[0-9]+)$");
    private static final Pattern HOST_CHARS = Pattern.compile("^[a-z0-9.-]+$");
    private static final String[] BLOCKED_SUFFIXES = {
            ".localhost", ".local", ".internal", ".localdomain", ".home.arpa"
    };

    private final int maxLength;
    private final boolean resolveDns;
    private final HostResolver resolver;

    public UrlValidator(int maxLength) {
        this(maxLength, false, InetAddress::getAllByName);
    }

    public UrlValidator(int maxLength, boolean resolveDns, HostResolver resolver) {
        this.maxLength = maxLength;
        this.resolveDns = resolveDns;
        this.resolver = resolver;
    }

    /**
     * @return the URL in a normalised, pure-ASCII form that is safe to put in a {@code Location} header
     * @throws InvalidUrlException if the URL must be rejected
     */
    public String validate(String raw) {
        if (raw == null || raw.isBlank()) {
            throw invalid("url is required");
        }
        String url = raw.strip();
        if (url.length() > maxLength) {
            throw invalid("url is too long (max " + maxLength + " characters)");
        }
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c <= 0x20 || c == 0x7f) {
                throw invalid("url must not contain whitespace or control characters");
            }
        }

        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw invalid("url is not a valid URL");
        }

        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            throw invalid("only http and https URLs are allowed");
        }
        if (uri.getRawUserInfo() != null) {
            throw invalid("urls with embedded credentials are not allowed");
        }
        String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            throw invalid("url must contain a valid host");
        }
        int port = uri.getPort();
        if (port != -1 && (port < 1 || port > 65535)) {
            throw invalid("url has an invalid port");
        }

        checkHost(host.toLowerCase(Locale.ROOT));
        return uri.toASCIIString();
    }

    // ------------------------------------------------------------------ host checks

    private void checkHost(String host) {
        if (host.startsWith("[") && host.endsWith("]")) {
            byte[] v6 = parseIpv6(host.substring(1, host.length() - 1));
            if (v6 == null) {
                throw invalid("url contains an invalid IPv6 address");
            }
            rejectIfBlocked(v6, "IPv6 address");
            return;
        }

        while (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        if (host.isEmpty() || !HOST_CHARS.matcher(host).matches()) {
            throw invalid("url host must be ASCII (use punycode for internationalised domain names)");
        }
        String[] labels = host.split("\\.", -1);
        for (String label : labels) {
            if (label.isEmpty() || label.length() > 63) {
                throw invalid("url contains an invalid host name");
            }
        }

        // Anything whose last label is numeric is parsed as an IPv4 address by browsers and OS resolvers
        // (e.g. 2130706433, 0x7f.1, 0177.0.0.1, 127.1), so it must be treated as one - or rejected.
        if (NUMERIC_LABEL.matcher(labels[labels.length - 1]).matches()) {
            byte[] v4 = parseLegacyIpv4(labels);
            if (v4 == null) {
                throw invalid("url contains an invalid IP address");
            }
            rejectIfBlocked(v4, "IP address");
            return;
        }

        if (labels.length < 2) {
            throw invalid("url host must be a fully qualified domain name");
        }
        if (host.equals("localhost")) {
            throw invalid("localhost is not allowed");
        }
        for (String suffix : BLOCKED_SUFFIXES) {
            if (host.endsWith(suffix)) {
                throw invalid("internal host names are not allowed");
            }
        }

        if (resolveDns) {
            InetAddress[] addresses;
            try {
                addresses = resolver.resolve(host);
            } catch (UnknownHostException e) {
                throw invalid("url host could not be resolved");
            }
            for (InetAddress address : addresses) {
                rejectIfBlocked(address.getAddress(), "address the host resolves to");
            }
        }
    }

    private void rejectIfBlocked(byte[] address, String what) {
        boolean blocked = address.length == 4 ? isBlockedIpv4(address) : isBlockedIpv6(address);
        if (blocked) {
            throw invalid("the " + what + " is private, loopback, reserved or otherwise not publicly routable");
        }
    }

    // ------------------------------------------------------------------ IPv4

    /** inet_aton style parsing: 1-4 parts, each decimal, 0x-hex or 0-octal; the last part fills the remaining bytes. */
    static byte[] parseLegacyIpv4(String[] parts) {
        if (parts.length < 1 || parts.length > 4) {
            return null;
        }
        long[] values = new long[parts.length];
        for (int i = 0; i < parts.length; i++) {
            if (!NUMERIC_LABEL.matcher(parts[i]).matches()) {
                return null;
            }
            Long v = parseNumber(parts[i]);
            if (v == null) {
                return null;
            }
            values[i] = v;
        }
        long address = 0;
        for (int i = 0; i < parts.length - 1; i++) {
            if (values[i] > 255) {
                return null;
            }
            address |= values[i] << (8 * (3 - i));
        }
        long last = values[parts.length - 1];
        long maxLast = (1L << (8 * (5 - parts.length))) - 1;
        if (last > maxLast) {
            return null;
        }
        address |= last;
        return new byte[]{
                (byte) (address >>> 24), (byte) (address >>> 16), (byte) (address >>> 8), (byte) address
        };
    }

    private static Long parseNumber(String s) {
        try {
            if (s.length() > 2 && (s.startsWith("0x") || s.startsWith("0X"))) {
                return s.length() > 18 ? null : Long.parseLong(s.substring(2), 16);
            }
            if (s.startsWith("0x") || s.startsWith("0X")) {
                return null; // "0x" with no digits
            }
            if (s.length() > 1 && s.startsWith("0")) {
                return s.length() > 22 ? null : Long.parseLong(s.substring(1), 8);
            }
            return s.length() > 18 ? null : Long.parseLong(s);
        } catch (NumberFormatException e) {
            return null; // e.g. digit 8 or 9 in an octal number
        }
    }

    static boolean isBlockedIpv4(byte[] b) {
        int a = b[0] & 0xff;
        int c = b[1] & 0xff;
        int d = b[2] & 0xff;
        return a == 0                                   // 0.0.0.0/8 "this network"
                || a == 10                              // 10.0.0.0/8 private
                || (a == 100 && c >= 64 && c <= 127)    // 100.64.0.0/10 carrier-grade NAT
                || a == 127                             // loopback
                || (a == 169 && c == 254)               // link local, incl. cloud metadata 169.254.169.254
                || (a == 172 && c >= 16 && c <= 31)     // 172.16.0.0/12 private
                || (a == 192 && c == 0 && d == 0)       // 192.0.0.0/24 IETF protocol assignments
                || (a == 192 && c == 0 && d == 2)       // 192.0.2.0/24 documentation
                || (a == 192 && c == 88 && d == 99)     // 192.88.99.0/24 6to4 relay (deprecated)
                || (a == 192 && c == 168)               // 192.168.0.0/16 private
                || (a == 198 && (c == 18 || c == 19))   // 198.18.0.0/15 benchmarking
                || (a == 198 && c == 51 && d == 100)    // 198.51.100.0/24 documentation
                || (a == 203 && c == 0 && d == 113)     // 203.0.113.0/24 documentation
                || a >= 224;                            // multicast, reserved, broadcast
    }

    // ------------------------------------------------------------------ IPv6

    static boolean isBlockedIpv6(byte[] b) {
        if (b.length != 16) {
            return true;
        }
        if (allZero(b, 0, 12)) {
            return true; // ::/96 covers unspecified (::), loopback (::1) and deprecated IPv4-compatible addresses
        }
        if (allZero(b, 0, 10) && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff) {
            return isBlockedIpv4(new byte[]{b[12], b[13], b[14], b[15]}); // IPv4-mapped ::ffff:a.b.c.d
        }
        int b0 = b[0] & 0xff;
        int b1 = b[1] & 0xff;
        int b2 = b[2] & 0xff;
        int b3 = b[3] & 0xff;
        if (b0 == 0x00 && b1 == 0x64 && b2 == 0xff && b3 == 0x9b) { // 64:ff9b::/96 NAT64 (+ local-use 64:ff9b:1::/48)
            if ((b[4] & 0xff) == 0 && (b[5] & 0xff) == 0 && allZero(b, 6, 12)) {
                return isBlockedIpv4(new byte[]{b[12], b[13], b[14], b[15]});
            }
            return true;
        }
        if (b0 == 0x20 && b1 == 0x02) { // 2002::/16 6to4: embedded IPv4 in bytes 2..5
            return isBlockedIpv4(new byte[]{b[2], b[3], b[4], b[5]});
        }
        if (b0 == 0x20 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) {
            return true; // 2001::/32 Teredo
        }
        if (b0 == 0x20 && b1 == 0x01 && b2 == 0x0d && b3 == 0xb8) {
            return true; // 2001:db8::/32 documentation
        }
        if (b0 == 0x01 && allZero(b, 1, 8)) {
            return true; // 100::/64 discard-only
        }
        return b0 == 0xff                               // ff00::/8 multicast
                || (b0 & 0xfe) == 0xfc                  // fc00::/7 unique local
                || (b0 == 0xfe && (b1 & 0xc0) == 0x80)  // fe80::/10 link local
                || (b0 == 0xfe && (b1 & 0xc0) == 0xc0); // fec0::/10 site local (deprecated)
    }

    private static boolean allZero(byte[] b, int from, int to) {
        for (int i = from; i < to; i++) {
            if (b[i] != 0) {
                return false;
            }
        }
        return true;
    }

    /** Strict hand written IPv6 literal parser (no zone ids, no DNS fallback). Returns 16 bytes or null. */
    static byte[] parseIpv6(String s) {
        if (s.isEmpty() || s.indexOf('%') >= 0) {
            return null;
        }
        int dbl = s.indexOf("::");
        if (dbl != s.lastIndexOf("::")) {
            return null;
        }
        String head = dbl < 0 ? s : s.substring(0, dbl);
        String tail = dbl < 0 ? "" : s.substring(dbl + 2);
        List<Integer> headGroups = parseGroups(head, dbl < 0);
        List<Integer> tailGroups = parseGroups(tail, true);
        if (headGroups == null || tailGroups == null) {
            return null;
        }
        int total = headGroups.size() + tailGroups.size();
        if (dbl < 0 ? total != 8 : total > 7) {
            return null;
        }
        int[] groups = new int[8];
        for (int i = 0; i < headGroups.size(); i++) {
            groups[i] = headGroups.get(i);
        }
        for (int i = 0; i < tailGroups.size(); i++) {
            groups[8 - tailGroups.size() + i] = tailGroups.get(i);
        }
        byte[] out = new byte[16];
        for (int i = 0; i < 8; i++) {
            out[2 * i] = (byte) (groups[i] >>> 8);
            out[2 * i + 1] = (byte) groups[i];
        }
        return out;
    }

    private static List<Integer> parseGroups(String part, boolean allowIpv4AtEnd) {
        List<Integer> groups = new ArrayList<>();
        if (part.isEmpty()) {
            return groups;
        }
        String[] tokens = part.split(":", -1);
        for (int i = 0; i < tokens.length; i++) {
            String token = tokens[i];
            if (token.isEmpty()) {
                return null;
            }
            if (token.indexOf('.') >= 0) {
                if (!(allowIpv4AtEnd && i == tokens.length - 1)) {
                    return null;
                }
                int[] v4 = parseDottedQuad(token);
                if (v4 == null) {
                    return null;
                }
                groups.add((v4[0] << 8) | v4[1]);
                groups.add((v4[2] << 8) | v4[3]);
            } else {
                if (token.length() > 4) {
                    return null;
                }
                try {
                    groups.add(Integer.parseInt(token, 16));
                } catch (NumberFormatException e) {
                    return null;
                }
            }
        }
        return groups;
    }

    private static int[] parseDottedQuad(String s) {
        String[] parts = s.split("\\.", -1);
        if (parts.length != 4) {
            return null;
        }
        int[] out = new int[4];
        for (int i = 0; i < 4; i++) {
            String p = parts[i];
            if (p.isEmpty() || p.length() > 3 || (p.length() > 1 && p.startsWith("0"))) {
                return null;
            }
            for (int j = 0; j < p.length(); j++) {
                if (p.charAt(j) < '0' || p.charAt(j) > '9') {
                    return null;
                }
            }
            out[i] = Integer.parseInt(p);
            if (out[i] > 255) {
                return null;
            }
        }
        return out;
    }

    private static InvalidUrlException invalid(String message) {
        return new InvalidUrlException(message);
    }
}
