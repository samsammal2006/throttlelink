package com.throttlelink.config;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import com.throttlelink.ratelimit.Algorithm;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Everything configurable under the {@code throttlelink.*} prefix. Defaults live in application.yml. */
@ConfigurationProperties(prefix = "throttlelink")
public class ThrottleLinkProperties {

    /** SQLite database file. Parent directories are created on start-up. */
    private String dbPath = "./data/throttlelink.db";
    /** Public origin used to build short URLs, e.g. https://sho.rt . Empty = derive from the incoming request. */
    private String baseUrl = "";
    private int codeLength = 7;
    private int maxUrlLength = 2048;
    private long maxExpirySeconds = 315_360_000L;
    private long clickFlushIntervalMs = 1000;
    private final Cache cache = new Cache();
    private final Validation validation = new Validation();
    private final RateLimit rateLimit = new RateLimit();

    public static class Cache {
        private int maximumSize = 100_000;
        private Duration expireAfterWrite = Duration.ofMinutes(10);
        private int negativeMaximumSize = 10_000;
        private Duration negativeTtl = Duration.ofSeconds(30);

        public int getMaximumSize() {
            return maximumSize;
        }

        public void setMaximumSize(int maximumSize) {
            this.maximumSize = maximumSize;
        }

        public Duration getExpireAfterWrite() {
            return expireAfterWrite;
        }

        public void setExpireAfterWrite(Duration expireAfterWrite) {
            this.expireAfterWrite = expireAfterWrite;
        }

        public int getNegativeMaximumSize() {
            return negativeMaximumSize;
        }

        public void setNegativeMaximumSize(int negativeMaximumSize) {
            this.negativeMaximumSize = negativeMaximumSize;
        }

        public Duration getNegativeTtl() {
            return negativeTtl;
        }

        public void setNegativeTtl(Duration negativeTtl) {
            this.negativeTtl = negativeTtl;
        }
    }

    public static class Validation {
        /** Also resolve host names and reject those that resolve to private space. Off by default (see README). */
        private boolean resolveDns = false;

        public boolean isResolveDns() {
            return resolveDns;
        }

        public void setResolveDns(boolean resolveDns) {
            this.resolveDns = resolveDns;
        }
    }

    /** "At most {@code limit} requests per {@code window}". */
    public static class Rule {
        private int limit = 60;
        private Duration window = Duration.ofMinutes(1);

        public int getLimit() {
            return limit;
        }

        public void setLimit(int limit) {
            this.limit = limit;
        }

        public Duration getWindow() {
            return window;
        }

        public void setWindow(Duration window) {
            this.window = window;
        }
    }

    public static class RateLimit {
        private boolean enabled = true;
        private Algorithm algorithm = Algorithm.SLIDING_WINDOW_COUNTER;
        private int maxKeys = 100_000;
        private long cleanupIntervalMs = 60_000;
        /** Header that may carry an API key. Only keys listed in {@link #apiKeys} are honoured. */
        private String clientHeader = "X-API-Key";
        /** Trust the last X-Forwarded-For entry as the client IP. Enable only behind a proxy you control. */
        private boolean trustForwardedFor = false;
        /** Number of trusted proxies that append to X-Forwarded-For; the client is the hops-th entry from the right. */
        private int forwardedForHops = 1;
        private Rule defaultRule = new Rule();
        /** Route name (shorten, redirect, stats, default) -> rule. */
        private Map<String, Rule> routes = new LinkedHashMap<>();
        /** Known API key -> multiplier applied to every route limit (10 = ten times the normal limit). */
        private Map<String, Double> apiKeys = new LinkedHashMap<>();

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public Algorithm getAlgorithm() {
            return algorithm;
        }

        public void setAlgorithm(Algorithm algorithm) {
            this.algorithm = algorithm;
        }

        public int getMaxKeys() {
            return maxKeys;
        }

        public void setMaxKeys(int maxKeys) {
            this.maxKeys = maxKeys;
        }

        public long getCleanupIntervalMs() {
            return cleanupIntervalMs;
        }

        public void setCleanupIntervalMs(long cleanupIntervalMs) {
            this.cleanupIntervalMs = cleanupIntervalMs;
        }

        public String getClientHeader() {
            return clientHeader;
        }

        public void setClientHeader(String clientHeader) {
            this.clientHeader = clientHeader;
        }

        public boolean isTrustForwardedFor() {
            return trustForwardedFor;
        }

        public void setTrustForwardedFor(boolean trustForwardedFor) {
            this.trustForwardedFor = trustForwardedFor;
        }

        public int getForwardedForHops() {
            return forwardedForHops;
        }

        public void setForwardedForHops(int forwardedForHops) {
            this.forwardedForHops = forwardedForHops;
        }

        public Rule getDefaultRule() {
            return defaultRule;
        }

        public void setDefaultRule(Rule defaultRule) {
            this.defaultRule = defaultRule;
        }

        public Map<String, Rule> getRoutes() {
            return routes;
        }

        public void setRoutes(Map<String, Rule> routes) {
            this.routes = routes;
        }

        public Map<String, Double> getApiKeys() {
            return apiKeys;
        }

        public void setApiKeys(Map<String, Double> apiKeys) {
            this.apiKeys = apiKeys;
        }
    }

    public String getDbPath() {
        return dbPath;
    }

    public void setDbPath(String dbPath) {
        this.dbPath = dbPath;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public int getCodeLength() {
        return codeLength;
    }

    public void setCodeLength(int codeLength) {
        this.codeLength = codeLength;
    }

    public int getMaxUrlLength() {
        return maxUrlLength;
    }

    public void setMaxUrlLength(int maxUrlLength) {
        this.maxUrlLength = maxUrlLength;
    }

    public long getMaxExpirySeconds() {
        return maxExpirySeconds;
    }

    public void setMaxExpirySeconds(long maxExpirySeconds) {
        this.maxExpirySeconds = maxExpirySeconds;
    }

    public long getClickFlushIntervalMs() {
        return clickFlushIntervalMs;
    }

    public void setClickFlushIntervalMs(long clickFlushIntervalMs) {
        this.clickFlushIntervalMs = clickFlushIntervalMs;
    }

    public Cache getCache() {
        return cache;
    }

    public Validation getValidation() {
        return validation;
    }

    public RateLimit getRateLimit() {
        return rateLimit;
    }
}
