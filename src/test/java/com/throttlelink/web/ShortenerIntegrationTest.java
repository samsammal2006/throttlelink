package com.throttlelink.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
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
import org.springframework.test.web.servlet.MvcResult;

/** End-to-end HTTP tests (MockMvc) with generous rate limits; 429 behaviour is covered in RateLimitIntegrationTest. */
@SpringBootTest(properties = {
        "throttlelink.db-path=target/test-db/shortener-${random.uuid}.db",
        "throttlelink.click-flush-interval-ms=3600000",
        "throttlelink.rate-limit.default-rule.limit=100000",
        "throttlelink.rate-limit.routes.shorten.limit=100000",
        "throttlelink.rate-limit.routes.redirect.limit=100000",
        "throttlelink.rate-limit.routes.stats.limit=100000"
})
@AutoConfigureMockMvc
class ShortenerIntegrationTest {

    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(System.currentTimeMillis());
        }
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    MutableClock clock;

    private String body(Object... keyValues) throws Exception {
        Map<String, Object> map = new java.util.LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return json.writeValueAsString(map);
    }

    private MvcResult shorten(String requestBody) throws Exception {
        return mvc.perform(post("/api/shorten").contentType(MediaType.APPLICATION_JSON).content(requestBody))
                .andReturn();
    }

    private String createCode(String url) throws Exception {
        MvcResult result = shorten(body("url", url));
        assertTrue(result.getResponse().getStatus() == 201, result.getResponse().getContentAsString());
        return JsonPath.read(result.getResponse().getContentAsString(), "$.code");
    }

    // ------------------------------------------------------------------ shorten

    @Test
    @DisplayName("POST /api/shorten returns 201 with the code, the short URL and the original URL")
    void shortenReturnsCode() throws Exception {
        mvc.perform(post("/api/shorten").contentType(MediaType.APPLICATION_JSON)
                        .content(body("url", "https://example.com/some/long/path?x=1")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code", notNullValue()))
                .andExpect(jsonPath("$.shortUrl", startsWith("http://localhost/")))
                .andExpect(jsonPath("$.originalUrl", is("https://example.com/some/long/path?x=1")))
                .andExpect(jsonPath("$.createdAt", notNullValue()))
                .andExpect(jsonPath("$.expiresAt", nullValue()))
                .andExpect(header().string("X-RateLimit-Remaining", notNullValue()));
    }

    @Test
    @DisplayName("generated codes are 7 base62 characters and distinct per request")
    void generatedCodes() throws Exception {
        String a = createCode("https://example.com/a");
        String b = createCode("https://example.com/a");
        assertTrue(a.matches("[0-9A-Za-z]{7}"), a);
        assertTrue(!a.equals(b), "same URL shortened twice must give two distinct codes");
    }

    @Test
    @DisplayName("custom alias is used, a duplicate gets 409, invalid or reserved aliases get 400")
    void customAlias() throws Exception {
        mvc.perform(post("/api/shorten").contentType(MediaType.APPLICATION_JSON)
                        .content(body("url", "https://example.com", "customAlias", "it-alias_1")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code", is("it-alias_1")))
                .andExpect(jsonPath("$.shortUrl", endsWith("/it-alias_1")));

        mvc.perform(post("/api/shorten").contentType(MediaType.APPLICATION_JSON)
                        .content(body("url", "https://example.org", "customAlias", "it-alias_1")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error", is("alias_taken")));

        for (String bad : List.of("ab", "has space", "semi;colon", "api", "x".repeat(40))) {
            mvc.perform(post("/api/shorten").contentType(MediaType.APPLICATION_JSON)
                            .content(body("url", "https://example.org", "customAlias", bad)))
                    .andExpect(status().isBadRequest());
        }
    }

    // ------------------------------------------------------------------ redirect + stats

    @Test
    @DisplayName("GET /{code} answers 302 with the Location header and counts the click")
    void redirectAndStats() throws Exception {
        String code = createCode("https://example.com/target?a=b");

        mvc.perform(get("/" + code))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://example.com/target?a=b"))
                .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get("/" + code)).andExpect(status().isFound());
        mvc.perform(get("/" + code)).andExpect(status().isFound());

        mvc.perform(get("/api/stats/" + code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code", is(code)))
                .andExpect(jsonPath("$.url", is("https://example.com/target?a=b")))
                .andExpect(jsonPath("$.totalClicks", is(3)))
                .andExpect(jsonPath("$.createdAt", notNullValue()))
                .andExpect(jsonPath("$.expiresAt", nullValue()))
                .andExpect(jsonPath("$.expired", is(false)))
                .andExpect(jsonPath("$.clicksPerDay", hasSize(1)))
                .andExpect(jsonPath("$.clicksPerDay[0].date", is(LocalDate.now(clock).toString())))
                .andExpect(jsonPath("$.clicksPerDay[0].clicks", is(3)));
    }

    @Test
    @DisplayName("HEAD requests are redirected but not counted as clicks")
    void headIsNotCounted() throws Exception {
        String code = createCode("https://example.com/head");
        mvc.perform(head("/" + code)).andExpect(status().isFound());
        mvc.perform(get("/api/stats/" + code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClicks", is(0)))
                .andExpect(jsonPath("$.clicksPerDay", hasSize(0)));
    }

    @Test
    @DisplayName("unknown codes give 404 for redirect and stats")
    void unknownCode() throws Exception {
        mvc.perform(get("/doesNotExist1")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("not_found")));
        mvc.perform(get("/api/stats/doesNotExist1")).andExpect(status().isNotFound());
        mvc.perform(get("/" + "z".repeat(60))).andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------ expiry

    @Test
    @DisplayName("expired links answer 410 on redirect, but stats stay available and say expired")
    void expiry() throws Exception {
        MvcResult created = shorten(body("url", "https://example.com/temp", "expiresInSeconds", 60));
        String code = JsonPath.read(created.getResponse().getContentAsString(), "$.code");
        String expiresAt = JsonPath.read(created.getResponse().getContentAsString(), "$.expiresAt");
        assertTrue(expiresAt != null && !expiresAt.isBlank());

        mvc.perform(get("/" + code)).andExpect(status().isFound());

        clock.advance(Duration.ofSeconds(61));

        mvc.perform(get("/" + code))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.error", is("expired")));
        mvc.perform(get("/api/stats/" + code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expired", is(true)))
                .andExpect(jsonPath("$.totalClicks", is(1)));
    }

    // ------------------------------------------------------------------ validation

    @Test
    @DisplayName("invalid input is rejected with 400 and a JSON error")
    void invalidInput() throws Exception {
        List<String> bodies = List.of(
                body("url", "not a url"),
                body("url", "ftp://example.com/file"),
                body("url", "javascript:alert(1)"),
                body("url", ""),
                body("customAlias", "abc"),
                body("url", "https://example.com", "expiresInSeconds", 0),
                body("url", "https://example.com", "expiresInSeconds", -10),
                body("url", "https://example.com", "expiresInSeconds", 999_999_999_999L),
                "{not json",
                "[]",
                "");
        for (String requestBody : bodies) {
            mvc.perform(post("/api/shorten").contentType(MediaType.APPLICATION_JSON).content(requestBody))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error", is("bad_request")))
                    .andExpect(jsonPath("$.message", notNullValue()));
        }
    }

    @Test
    @DisplayName("SSRF: localhost, private ranges, metadata endpoints, IP tricks and IPv6 are all rejected")
    void ssrfBlocking() throws Exception {
        List<String> blocked = List.of(
                "http://localhost/admin", "http://LOCALHOST:8080", "http://foo.localhost",
                "http://127.0.0.1", "http://127.0.0.1:9200/_cat", "http://127.1", "http://2130706433",
                "http://0x7f000001", "http://0177.0.0.1", "http://0.0.0.0",
                "http://10.0.0.5", "http://172.16.5.4", "http://172.31.255.255", "http://192.168.1.1",
                "http://169.254.169.254/latest/meta-data/", "http://100.64.0.1",
                "http://[::1]/", "http://[::ffff:127.0.0.1]/", "http://[fe80::1]/", "http://[fd00::1]/",
                "http://metadata.google.internal/", "http://printer.local/", "http://intranet/",
                "http://user:pass@example.com/", "http://example.com@127.0.0.1/");
        for (String url : blocked) {
            mvc.perform(post("/api/shorten").contentType(MediaType.APPLICATION_JSON).content(body("url", url)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error", is("bad_request")));
        }
    }

    // ------------------------------------------------------------------ misc

    @Test
    @DisplayName("health and the static front-end are served and are not rate limited")
    void staticAndHealth() throws Exception {
        mvc.perform(get("/api/health")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("UP")))
                .andExpect(header().doesNotExist("X-RateLimit-Remaining"));
        mvc.perform(get("/index.html")).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("text/html")));
        mvc.perform(get("/app.js")).andExpect(status().isOk());
        mvc.perform(get("/styles.css")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("rate limit headers are present on normal responses")
    void rateLimitHeaders() throws Exception {
        mvc.perform(get("/api/stats/nothing-here"))
                .andExpect(status().isNotFound())
                .andExpect(header().string("X-RateLimit-Limit", "100000"))
                .andExpect(header().string("X-RateLimit-Remaining", notNullValue()))
                .andExpect(header().string("X-RateLimit-Reset", notNullValue()));
    }
}
