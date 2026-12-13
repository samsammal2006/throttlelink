package com.throttlelink.web;

import java.time.Instant;

/** Response of {@code POST /api/shorten}. {@code expiresAt} is null for links that never expire. */
public record ShortenResponse(String code, String shortUrl, String originalUrl, Instant createdAt, Instant expiresAt) {
}
