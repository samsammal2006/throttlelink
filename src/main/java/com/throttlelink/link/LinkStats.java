package com.throttlelink.link;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Read model returned by {@code GET /api/stats/{code}}. Days are UTC calendar days. */
public record LinkStats(
        String code,
        String url,
        long totalClicks,
        Instant createdAt,
        Instant expiresAt,
        boolean expired,
        List<DailyClicks> clicksPerDay) {

    public record DailyClicks(LocalDate date, long clicks) {
    }
}
