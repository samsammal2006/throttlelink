package com.throttlelink.web;

import java.util.regex.Pattern;

/**
 * Decides which IP address a request is rate limited under. Free of Spring/Servlet types so it can be unit tested.
 *
 * <p>When the app runs behind reverse proxies, the TCP peer is the nearest proxy, not the user. Each proxy appends
 * the address it received the request from to {@code X-Forwarded-For}, so the real client is the entry that the
 * <em>first trusted proxy</em> appended: counting from the right, the {@code hops}-th entry. Entries to its left are
 * supplied by the client and can be forged, so they are never used.
 *
 * <p>{@code hops} = number of trusted proxies between the internet and this app that each append to the header
 * (1 for a single nginx/Caddy/load balancer). If the header has fewer entries than expected, or contains anything that
 * does not look like an IP address, the TCP peer address is used instead.
 */
public final class ClientIp {

    private static final int MAX_LENGTH = 45; // longest textual IPv6 address
    private static final Pattern LOOKS_LIKE_IP = Pattern.compile("[0-9A-Fa-f:.]+");

    private ClientIp() {
    }

    public static String resolve(String remoteAddr, String forwardedFor, boolean trustForwardedFor, int hops) {
        if (!trustForwardedFor || forwardedFor == null || forwardedFor.isBlank() || hops < 1) {
            return remoteAddr;
        }
        String[] entries = forwardedFor.split(",", -1);
        int index = entries.length - hops;
        if (index < 0) {
            return remoteAddr;
        }
        String candidate = entries[index].strip();
        if (candidate.isEmpty() || candidate.length() > MAX_LENGTH || !LOOKS_LIKE_IP.matcher(candidate).matches()) {
            return remoteAddr;
        }
        return candidate;
    }
}
