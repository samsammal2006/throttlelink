package com.throttlelink.web;

/** Body of {@code POST /api/shorten}. Only {@code url} is required. */
public record ShortenRequest(String url, String customAlias, Long expiresInSeconds) {
}
