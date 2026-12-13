package com.throttlelink.web;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ClientIpTest {

    private static final String PEER = "10.0.0.7"; // the nearest proxy, as seen on the TCP connection

    @Test
    @DisplayName("without trust, the header is ignored completely")
    void notTrusted() {
        assertEquals(PEER, ClientIp.resolve(PEER, "203.0.113.9", false, 1));
    }

    @Test
    @DisplayName("one trusted proxy: the entry it appended (the last one) is the client")
    void oneProxy() {
        assertEquals("203.0.113.9", ClientIp.resolve(PEER, "203.0.113.9", true, 1));
    }

    @Test
    @DisplayName("forged entries on the left are never used")
    void spoofedPrefixIsIgnored() {
        assertEquals("203.0.113.9", ClientIp.resolve(PEER, "1.2.3.4, 5.6.7.8, 203.0.113.9", true, 1));
    }

    @Test
    @DisplayName("two trusted proxies: the client is the second entry from the right")
    void twoProxies() {
        assertEquals("203.0.113.9", ClientIp.resolve(PEER, "6.6.6.6, 203.0.113.9, 172.16.0.4", true, 2));
    }

    @Test
    @DisplayName("fewer entries than trusted hops means the chain is not what we expect: use the TCP peer")
    void headerShorterThanHops() {
        assertEquals(PEER, ClientIp.resolve(PEER, "203.0.113.9", true, 2));
    }

    @Test
    @DisplayName("missing, blank or invalid headers fall back to the TCP peer")
    void fallbacks() {
        assertEquals(PEER, ClientIp.resolve(PEER, null, true, 1));
        assertEquals(PEER, ClientIp.resolve(PEER, "   ", true, 1));
        assertEquals(PEER, ClientIp.resolve(PEER, "not-an-ip", true, 1));
        assertEquals(PEER, ClientIp.resolve(PEER, "1.2.3.4,", true, 1));
        assertEquals(PEER, ClientIp.resolve(PEER, "1".repeat(60), true, 1));
        assertEquals(PEER, ClientIp.resolve(PEER, "203.0.113.9", true, 0));
    }

    @Test
    @DisplayName("IPv6 clients are supported")
    void ipv6() {
        assertEquals("2001:db8::1", ClientIp.resolve(PEER, " 2001:db8::1 ", true, 1));
    }
}
