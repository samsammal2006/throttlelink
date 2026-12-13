package com.throttlelink.link;

import java.time.Instant;

/**
 * An immutable short link. {@code expiresAt} is {@code null} for links that never expire.
 * Click counts are intentionally not part of this record so that cached instances never go stale.
 */
public record Link(String code, String url, Instant createdAt, Instant expiresAt) {

    public boolean isExpired(Instant now) {
        return expiresAt != null && !now.isBefore(expiresAt);
    }
}
