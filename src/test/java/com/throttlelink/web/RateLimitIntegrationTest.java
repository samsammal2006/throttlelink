package com.throttlelink.web;

import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import com.throttlelink.support.MutableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * 429 behaviour with tiny limits: shorten = 3/min, redirect = 2/min, stats = 4/min, everything else 5/min.
 * Every test uses its own client IP so tests cannot influence each other.
 */
@SpringBootTest(properties = {
        "throttlelink.db-path=target/test-db/ratelimit-${random.uuid}.db",
        "throttlelink.click-flush-interval-ms=3600000",
        "throttlelink.rate-limit.algorithm=TOKEN_BUCKET",
        "throttlelink.rate-limit.default-rule.limit=5",
        "throttlelink.rate-limit.routes.shorten.limit=3",
        "throttlelink.rate-limit.routes.redirect.limit=2",
        "throttlelink.rate-limit.routes.stats.limit=4",
        "throttlelink.rate-limit.api-keys.premium-key=10"
})
@AutoConfigureMockMvc
class RateLimitIntegrationTest {

    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(System.currentTimeMillis());
        }
    }

    private static final AtomicInteger NEXT_IP = new AtomicInteger(1);

    @Autowired
    MockMvc mvc;
    @Autowired
    MutableClock clock;

    private static String newIp() {
        int n = NEXT_IP.getAndIncrement();
        return "10.20." + (n / 250) + "." + (n % 250 + 1);
    }

    private static RequestPostProcessor from(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private ResultActions shorten(String ip, String... extraHeaderNameValue) throws Exception {
        var request = post("/api/shorten").with(from(ip)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://example.com/x\"}");
        for (int i = 0; i + 1 < extraHeaderNameValue.length; i += 2) {
            request.header(extraHeaderNameValue[i], extraHeaderNameValue[i + 1]);
        }
        return mvc.perform(request);
    }

    @Test
    @DisplayName("after the limit is used up the API answers 429 with Retry-After and X-RateLimit-Remaining: 0")
    void returns429WithHeaders() throws Exception {
        String ip = newIp();
        shorten(ip).andExpect(status().isCreated()).andExpect(header().string("X-RateLimit-Remaining", "2"))
                .andExpect(header().string("X-RateLimit-Limit", "3"));
        shorten(ip).andExpect(status().isCreated()).andExpect(header().string("X-RateLimit-Remaining", "1"));
        shorten(ip).andExpect(status().isCreated()).andExpect(header().string("X-RateLimit-Remaining", "0"));

        shorten(ip)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("X-RateLimit-Remaining", "0"))
                .andExpect(header().string("Retry-After", notNullValue()))
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("application/json")))
                .andExpect(jsonPath("$.error", is("rate_limited")))
                .andExpect(jsonPath("$.retryAfterSeconds", greaterThanOrEqualTo(1)));
    }

    @Test
    @DisplayName("Retry-After is a whole number of seconds that matches the limiter's refill time")
    void retryAfterValue() throws Exception {
        String ip = newIp();
        for (int i = 0; i < 3; i++) {
            shorten(ip).andExpect(status().isCreated());
        }
        String retryAfter = shorten(ip).andExpect(status().isTooManyRequests()).andReturn()
                .getResponse().getHeader("Retry-After");
        long seconds = Long.parseLong(retryAfter);
        // 3 requests per minute = one token every 20 seconds
        assertEquals(20L, seconds);
    }

    @Test
    @DisplayName("the limit is per client: another IP is unaffected")
    void limitsArePerClient() throws Exception {
        String noisy = newIp();
        String quiet = newIp();
        for (int i = 0; i < 4; i++) {
            shorten(noisy);
        }
        shorten(noisy).andExpect(status().isTooManyRequests());
        shorten(quiet).andExpect(status().isCreated());
    }

    @Test
    @DisplayName("limits are per route: exhausting /api/shorten does not block redirects or stats")
    void limitsArePerRoute() throws Exception {
        String ip = newIp();
        for (int i = 0; i < 4; i++) {
            shorten(ip);
        }
        shorten(ip).andExpect(status().isTooManyRequests());
        mvc.perform(get("/api/stats/unknown").with(from(ip))).andExpect(status().isNotFound());
        mvc.perform(get("/unknown").with(from(ip))).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("redirects have their own, lower limit and 429 applies to them too")
    void redirectRoute() throws Exception {
        String ip = newIp();
        mvc.perform(get("/nothing").with(from(ip))).andExpect(status().isNotFound())
                .andExpect(header().string("X-RateLimit-Limit", "2"));
        mvc.perform(get("/nothing").with(from(ip))).andExpect(status().isNotFound());
        mvc.perform(get("/nothing").with(from(ip))).andExpect(status().isTooManyRequests());
    }

    @Test
    @DisplayName("unknown API paths fall under the default rule so scanners are limited too")
    void defaultRoute() throws Exception {
        String ip = newIp();
        for (int i = 0; i < 5; i++) {
            mvc.perform(get("/api/unknown").with(from(ip))).andExpect(status().isNotFound());
        }
        mvc.perform(get("/api/unknown").with(from(ip))).andExpect(status().isTooManyRequests());
    }

    @Test
    @DisplayName("a configured API key gets its multiplier (3 x 10 = 30 per minute)")
    void apiKeyMultiplier() throws Exception {
        String ip = newIp();
        for (int i = 0; i < 30; i++) {
            shorten(ip, "X-API-Key", "premium-key").andExpect(status().isCreated());
        }
        shorten(ip, "X-API-Key", "premium-key").andExpect(status().isTooManyRequests());
        shorten(ip).andExpect(status().isCreated()); // same IP without the key still has its own, separate budget
    }

    @Test
    @DisplayName("unknown API keys are ignored, so inventing a new key per request does not evade the limit")
    void unknownApiKeysDoNotHelp() throws Exception {
        String ip = newIp();
        for (int i = 0; i < 3; i++) {
            shorten(ip, "X-API-Key", "made-up-" + i).andExpect(status().isCreated());
        }
        shorten(ip, "X-API-Key", "made-up-999").andExpect(status().isTooManyRequests());
    }

    @Test
    @DisplayName("X-Forwarded-For is ignored unless trust-forwarded-for is enabled")
    void forwardedForIsIgnoredByDefault() throws Exception {
        String ip = newIp();
        for (int i = 0; i < 3; i++) {
            shorten(ip, "X-Forwarded-For", "203.0.113." + i).andExpect(status().isCreated());
        }
        shorten(ip, "X-Forwarded-For", "203.0.113.200").andExpect(status().isTooManyRequests());
    }

    @Test
    @DisplayName("budget returns as time passes")
    void recoversOverTime() throws Exception {
        String ip = newIp();
        for (int i = 0; i < 3; i++) {
            shorten(ip).andExpect(status().isCreated());
        }
        shorten(ip).andExpect(status().isTooManyRequests());

        clock.advance(Duration.ofSeconds(19));
        shorten(ip).andExpect(status().isTooManyRequests());
        clock.advance(Duration.ofSeconds(1)); // one token (20s) has refilled
        shorten(ip).andExpect(status().isCreated());
        shorten(ip).andExpect(status().isTooManyRequests());

        clock.advance(Duration.ofMinutes(2));
        for (int i = 0; i < 3; i++) {
            shorten(ip).andExpect(status().isCreated());
        }
    }

    @Test
    @DisplayName("the front-end files and the health probe are never limited")
    void exemptPaths() throws Exception {
        String ip = newIp();
        for (int i = 0; i < 30; i++) {
            mvc.perform(get("/index.html").with(from(ip))).andExpect(status().isOk())
                    .andExpect(header().doesNotExist("X-RateLimit-Remaining"));
            mvc.perform(get("/api/health").with(from(ip))).andExpect(status().isOk());
        }
    }
}
