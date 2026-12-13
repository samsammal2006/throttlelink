package com.throttlelink.web;

import java.util.Set;
import java.util.regex.Pattern;

/** Route classification shared by the rate limit filter and the controllers. */
public final class Routes {

    /** Path variable regex for short codes. Length is enforced separately (see LinkService.MAX_CODE_LENGTH). */
    public static final String CODE_PATTERN = "[A-Za-z0-9_-]+";

    public static final String SHORTEN = "shorten";
    public static final String REDIRECT = "redirect";
    public static final String STATS = "stats";
    public static final String DEFAULT = "default";

    /** Static front-end files and the health probe are never rate limited; everything else is. */
    private static final Set<String> EXEMPT = Set.of(
            "/", "/index.html", "/styles.css", "/app.js", "/api/health");

    private static final Pattern CODE_PATH = Pattern.compile("^/" + CODE_PATTERN + "$");

    private Routes() {
    }

    /**
     * Maps a request to the name of the rate limit rule that applies, or {@code null} if it is exempt.
     * Unknown paths fall into {@link #DEFAULT} so that probing/scanning traffic is limited too.
     */
    public static String classify(String method, String path) {
        if (EXEMPT.contains(path)) {
            return null;
        }
        if (path.equals("/api/shorten") && "POST".equals(method)) {
            return SHORTEN;
        }
        if (path.startsWith("/api/stats/")) {
            return STATS;
        }
        if (path.startsWith("/api/")) {
            return DEFAULT;
        }
        if (("GET".equals(method) || "HEAD".equals(method)) && CODE_PATH.matcher(path).matches()) {
            return REDIRECT;
        }
        return DEFAULT;
    }
}
