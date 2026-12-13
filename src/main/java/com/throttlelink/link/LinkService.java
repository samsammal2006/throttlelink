package com.throttlelink.link;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.throttlelink.config.ThrottleLinkProperties;
import com.throttlelink.link.LinkExceptions.AliasTakenException;
import com.throttlelink.link.LinkExceptions.InvalidRequestException;
import com.throttlelink.link.LinkExceptions.LinkExpiredException;
import com.throttlelink.link.LinkExceptions.LinkNotFoundException;
import org.springframework.stereotype.Service;

/** Creates, resolves and reports on short links. A Caffeine cache sits in front of the database for redirects. */
@Service
public class LinkService {

    public static final int MAX_CODE_LENGTH = 32;
    static final Pattern ALIAS = Pattern.compile("^[A-Za-z0-9_-]{3," + MAX_CODE_LENGTH + "}$");
    static final Set<String> RESERVED = Set.of("api", "index", "favicon", "robots", "static", "assets", "health", "admin");
    private static final int MAX_GENERATION_ATTEMPTS = 10;
    private static final int STATS_MAX_DAYS = 366;

    private final LinkRepository repository;
    private final ClickRecorder clicks;
    private final UrlValidator validator;
    private final CodeGenerator codes;
    private final Clock clock;
    private final ThrottleLinkProperties props;
    private final Cache<String, Link> cache;
    private final Cache<String, Boolean> misses;

    public LinkService(LinkRepository repository, ClickRecorder clicks, UrlValidator validator,
                       CodeGenerator codes, Clock clock, ThrottleLinkProperties props) {
        this.repository = repository;
        this.clicks = clicks;
        this.validator = validator;
        this.codes = codes;
        this.clock = clock;
        this.props = props;
        ThrottleLinkProperties.Cache cfg = props.getCache();
        this.cache = Caffeine.newBuilder()
                .maximumSize(cfg.getMaximumSize())
                .expireAfterWrite(cfg.getExpireAfterWrite())
                .build();
        this.misses = Caffeine.newBuilder()
                .maximumSize(cfg.getNegativeMaximumSize())
                .expireAfterWrite(cfg.getNegativeTtl())
                .build();
    }

    /**
     * @param customAlias      optional; blank is treated as absent
     * @param expiresInSeconds optional; null means the link never expires
     */
    public Link create(String url, String customAlias, Long expiresInSeconds) {
        String target = validator.validate(url);
        Instant now = clock.instant();

        Instant expiresAt = null;
        if (expiresInSeconds != null) {
            if (expiresInSeconds < 1 || expiresInSeconds > props.getMaxExpirySeconds()) {
                throw new InvalidRequestException(
                        "expiresInSeconds must be between 1 and " + props.getMaxExpirySeconds());
            }
            expiresAt = now.plusSeconds(expiresInSeconds);
        }

        Link link;
        if (customAlias != null && !customAlias.isBlank()) {
            String alias = customAlias.strip();
            if (!ALIAS.matcher(alias).matches()) {
                throw new InvalidRequestException(
                        "customAlias must be 3-" + MAX_CODE_LENGTH + " characters: letters, digits, '-' or '_'");
            }
            if (RESERVED.contains(alias.toLowerCase())) {
                throw new InvalidRequestException("customAlias '" + alias + "' is reserved");
            }
            link = new Link(alias, target, now, expiresAt);
            if (!repository.insertIfAbsent(link)) {
                throw new AliasTakenException(alias);
            }
        } else {
            link = insertWithGeneratedCode(target, now, expiresAt);
        }

        misses.invalidate(link.code());
        cache.put(link.code(), link);
        return link;
    }

    /** Collision handling: retry with a fresh random code; after a few clashes grow the code by one character. */
    private Link insertWithGeneratedCode(String target, Instant now, Instant expiresAt) {
        for (int attempt = 0; attempt < MAX_GENERATION_ATTEMPTS; attempt++) {
            int length = Math.min(MAX_CODE_LENGTH, props.getCodeLength() + (attempt >= MAX_GENERATION_ATTEMPTS / 2 ? 1 : 0));
            String code = codes.next(length);
            if (RESERVED.contains(code.toLowerCase())) {
                continue;
            }
            Link candidate = new Link(code, target, now, expiresAt);
            if (repository.insertIfAbsent(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not allocate a unique short code after " + MAX_GENERATION_ATTEMPTS + " attempts");
    }

    /**
     * Cache-first lookup used by redirects.
     *
     * @throws LinkNotFoundException if the code is unknown
     * @throws LinkExpiredException  if the link has expired
     */
    public Link resolve(String code) {
        if (code == null || code.length() > MAX_CODE_LENGTH || misses.getIfPresent(code) != null) {
            throw new LinkNotFoundException(code);
        }
        Link link = cache.get(code, c -> repository.find(c).orElse(null));
        if (link == null) {
            misses.put(code, Boolean.TRUE);
            throw new LinkNotFoundException(code);
        }
        if (link.isExpired(clock.instant())) {
            throw new LinkExpiredException(code);
        }
        return link;
    }

    public void recordClick(String code) {
        clicks.record(code);
    }

    /** Stats for any existing link, including expired ones. Pending clicks are flushed first. */
    public LinkStats stats(String code) {
        if (code == null || code.length() > MAX_CODE_LENGTH) {
            throw new LinkNotFoundException(code);
        }
        clicks.flush();
        LinkRepository.LinkRow row = repository.findWithClicks(code).orElseThrow(() -> new LinkNotFoundException(code));
        List<LinkStats.DailyClicks> perDay = repository.dailyClicks(code, STATS_MAX_DAYS);
        Link link = row.link();
        return new LinkStats(link.code(), link.url(), row.clicks(), link.createdAt(), link.expiresAt(),
                link.isExpired(clock.instant()), perDay);
    }
}
