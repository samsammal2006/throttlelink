package com.throttlelink.link;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Records clicks without touching the database on the redirect path.
 *
 * <p>Clicks are counted in memory per (code, UTC day) and written to SQLite in one transaction every flush interval,
 * on shutdown, and just before stats are read (so stats are always up to date). Trade-off: a hard crash can lose up
 * to one flush interval of clicks. Draining uses {@code ConcurrentHashMap.remove(key)}, which atomically hands over the
 * count, so concurrent clicks are never lost - they simply land in a new entry for the next batch.
 */
@Component
public class ClickRecorder {

    private static final Logger log = LoggerFactory.getLogger(ClickRecorder.class);

    private record Key(String code, LocalDate day) {
    }

    private final LinkRepository repository;
    private final Clock clock;
    private final ConcurrentHashMap<Key, Long> pending = new ConcurrentHashMap<>();

    public ClickRecorder(LinkRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** Counts one click for {@code code} today (UTC). Non-blocking. */
    public void record(String code) {
        pending.merge(new Key(code, LocalDate.now(clock)), 1L, Long::sum);
    }

    /** @return number of (code, day) counters written; 0 if nothing was pending or the write failed (it is retried) */
    public synchronized int flush() {
        if (pending.isEmpty()) {
            return 0;
        }
        List<LinkRepository.ClickDelta> batch = new ArrayList<>();
        for (Key key : new ArrayList<>(pending.keySet())) {
            Long count = pending.remove(key);
            if (count != null) {
                batch.add(new LinkRepository.ClickDelta(key.code(), key.day(), count));
            }
        }
        if (batch.isEmpty()) {
            return 0;
        }
        try {
            repository.applyClicks(batch);
            return batch.size();
        } catch (RuntimeException e) {
            log.warn("Could not persist {} click counters; will retry on the next flush", batch.size(), e);
            for (LinkRepository.ClickDelta d : batch) {
                pending.merge(new Key(d.code(), d.day()), d.count(), Long::sum);
            }
            return 0;
        }
    }

    @Scheduled(fixedDelayString = "${throttlelink.click-flush-interval-ms:1000}")
    public void scheduledFlush() {
        flush();
    }

    @PreDestroy
    public void flushOnShutdown() {
        flush();
    }
}
