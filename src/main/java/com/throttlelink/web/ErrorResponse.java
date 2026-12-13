package com.throttlelink.web;

/** Uniform JSON error body. */
public record ErrorResponse(String error, String message) {
}
