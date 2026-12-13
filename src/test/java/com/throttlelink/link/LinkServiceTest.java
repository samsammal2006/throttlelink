package com.throttlelink.link;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Random;

import com.throttlelink.config.ThrottleLinkProperties;
import com.throttlelink.link.LinkExceptions.AliasTakenException;
import com.throttlelink.link.LinkExceptions.InvalidRequestException;
import com.throttlelink.link.LinkExceptions.InvalidUrlException;
import com.throttlelink.link.LinkExceptions.LinkExpiredException;
import com.throttlelink.link.LinkExceptions.LinkNotFoundException;
import com.throttlelink.support.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

/** Service level tests against a real SQLite file (no Spring context). */
class LinkServiceTest {

    /** Hands out scripted codes first, then random ones. */
    private static final class ScriptedCodes implements CodeGenerator {
        final Deque<String> queue = new ArrayDeque<>();
        final Random random = new Random(1);
        int calls;

        @Override
        public String next(int length) {
            calls++;
            return queue.isEmpty() ? Base62.random(length, random) : queue.poll();
        }
    }

    @TempDir
    Path tempDir;

    private MutableClock clock;
    private ScriptedCodes codes;
    private ClickRecorder clicks;
    private LinkService service;

    @BeforeEach
    void setUp() {
        SQLiteDataSource ds = new SQLiteDataSource();
        ds.setUrl("jdbc:sqlite:" + tempDir.resolve("test.db"));
        LinkRepository repository = new LinkRepository(ds);
        clock = new MutableClock(MutableClock.DEFAULT_START);
        codes = new ScriptedCodes();
        clicks = new ClickRecorder(repository, clock);
        service = new LinkService(repository, clicks, new UrlValidator(2048), codes, clock, new ThrottleLinkProperties());
    }

    @Test
    @DisplayName("creates a link with a generated 7 character base62 code and resolves it")
    void createAndResolve() {
        Link link = service.create("https://example.com/page", null, null);
        assertEquals(7, link.code().length());
        assertEquals("https://example.com/page", link.url());
        assertNull(link.expiresAt());
        assertEquals(link, service.resolve(link.code()));
    }

    @Test
    @DisplayName("a code collision is detected and retried with a new code")
    void collisionIsRetried() {
        codes.queue.addAll(List.of("AAAAAAA", "AAAAAAA", "AAAAAAA", "BBBBBBB"));
        Link first = service.create("https://example.com/1", null, null);
        Link second = service.create("https://example.com/2", null, null);
        assertEquals("AAAAAAA", first.code());
        assertEquals("BBBBBBB", second.code());
        assertEquals("https://example.com/1", service.resolve("AAAAAAA").url());
        assertEquals("https://example.com/2", service.resolve("BBBBBBB").url());
    }

    @Test
    @DisplayName("after repeated collisions the generated code grows by one character")
    void codeGrowsAfterManyCollisions() {
        service.create("https://example.com/1", "AAAAAAA", null); // occupy the code the generator keeps producing
        for (int i = 0; i < 5; i++) {
            codes.queue.add("AAAAAAA");
        }
        Link link = service.create("https://example.com/2", null, null);
        assertEquals(8, link.code().length(), "6th attempt uses length 8");
    }

    @Test
    @DisplayName("gives up with an exception when no unique code can be found")
    void allocationFailure() {
        service.create("https://example.com/1", "AAAAAAA", null);
        for (int i = 0; i < 10; i++) {
            codes.queue.add("AAAAAAA");
        }
        assertThrows(IllegalStateException.class, () -> service.create("https://example.com/2", null, null));
    }

    @Test
    @DisplayName("custom aliases: accepted, conflict detected, invalid and reserved rejected")
    void customAliases() {
        Link link = service.create("https://example.com", "my-link_1", null);
        assertEquals("my-link_1", link.code());
        assertThrows(AliasTakenException.class, () -> service.create("https://example.org", "my-link_1", null));
        assertThrows(InvalidRequestException.class, () -> service.create("https://example.org", "ab", null));
        assertThrows(InvalidRequestException.class, () -> service.create("https://example.org", "has space", null));
        assertThrows(InvalidRequestException.class, () -> service.create("https://example.org", "a/b/c", null));
        assertThrows(InvalidRequestException.class, () -> service.create("https://example.org", "x".repeat(33), null));
        assertThrows(InvalidRequestException.class, () -> service.create("https://example.org", "API", null));
        assertEquals("https://example.com", service.resolve("my-link_1").url(), "original is untouched");
    }

    @Test
    @DisplayName("a blank alias means 'generate one'")
    void blankAliasIsIgnored() {
        Link link = service.create("https://example.com", "   ", null);
        assertEquals(7, link.code().length());
    }

    @Test
    @DisplayName("invalid URLs are rejected before anything is stored")
    void invalidUrl() {
        assertThrows(InvalidUrlException.class, () -> service.create("http://127.0.0.1/admin", null, null));
        assertThrows(InvalidUrlException.class, () -> service.create("ftp://example.com", null, null));
        assertEquals(0, codes.calls, "no code should even be generated");
    }

    @Test
    @DisplayName("expiresInSeconds is validated")
    void expiryValidation() {
        assertThrows(InvalidRequestException.class, () -> service.create("https://example.com", null, 0L));
        assertThrows(InvalidRequestException.class, () -> service.create("https://example.com", null, -5L));
        assertThrows(InvalidRequestException.class,
                () -> service.create("https://example.com", null, 315_360_001L));
        Link ok = service.create("https://example.com", null, 315_360_000L);
        assertNotNull(ok.expiresAt());
    }

    @Test
    @DisplayName("links expire exactly at expiresAt: resolve throws, stats still work and report expired")
    void expiry() {
        Link link = service.create("https://example.com", null, 60L);
        assertEquals(clock.instant().plusSeconds(60), link.expiresAt());

        clock.advance(Duration.ofSeconds(59));
        assertEquals(link.code(), service.resolve(link.code()).code());

        clock.advance(Duration.ofSeconds(1));
        assertThrows(LinkExpiredException.class, () -> service.resolve(link.code()));
        assertTrue(service.stats(link.code()).expired());
    }

    @Test
    @DisplayName("unknown codes raise not-found, also on repeated (negatively cached) lookups")
    void unknownCode() {
        assertThrows(LinkNotFoundException.class, () -> service.resolve("nope123"));
        assertThrows(LinkNotFoundException.class, () -> service.resolve("nope123"));
        assertThrows(LinkNotFoundException.class, () -> service.stats("nope123"));
        assertThrows(LinkNotFoundException.class, () -> service.resolve("x".repeat(40)));
    }

    @Test
    @DisplayName("creating a link whose code was recently looked up and missed works immediately")
    void negativeCacheIsInvalidatedOnCreate() {
        assertThrows(LinkNotFoundException.class, () -> service.resolve("fresh-alias"));
        service.create("https://example.com", "fresh-alias", null);
        assertEquals("https://example.com", service.resolve("fresh-alias").url());
    }

    @Test
    @DisplayName("clicks are aggregated per UTC day and totalled")
    void clickStatistics() {
        Link link = service.create("https://example.com", null, null);
        LocalDate day1 = LocalDate.now(clock);

        for (int i = 0; i < 3; i++) {
            service.recordClick(link.code());
        }
        clock.advance(Duration.ofDays(1));
        LocalDate day2 = LocalDate.now(clock);
        for (int i = 0; i < 2; i++) {
            service.recordClick(link.code());
        }

        LinkStats stats = service.stats(link.code()); // flushes pending clicks first
        assertEquals(5, stats.totalClicks());
        assertEquals(List.of(new LinkStats.DailyClicks(day1, 3), new LinkStats.DailyClicks(day2, 2)),
                stats.clicksPerDay());
        assertEquals(link.createdAt(), stats.createdAt());
        assertEquals("https://example.com", stats.url());

        service.recordClick(link.code());
        LinkStats later = service.stats(link.code());
        assertEquals(6, later.totalClicks(), "later clicks accumulate");
        assertEquals(2, later.clicksPerDay().size(), "still two distinct days");
        assertEquals(3, later.clicksPerDay().get(1).clicks(), "day 2 now has 3 clicks");
    }

    @Test
    @DisplayName("a link without clicks has empty daily stats")
    void noClicks() {
        Link link = service.create("https://example.com", null, null);
        LinkStats stats = service.stats(link.code());
        assertEquals(0, stats.totalClicks());
        assertTrue(stats.clicksPerDay().isEmpty());
    }
}
