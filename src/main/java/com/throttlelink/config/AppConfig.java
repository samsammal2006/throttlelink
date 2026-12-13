package com.throttlelink.config;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;

import com.throttlelink.link.UrlValidator;
import com.throttlelink.ratelimit.RateLimitRule;
import com.throttlelink.ratelimit.RateLimiterRegistry;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Wires the framework-free rate limiter core and the SQLite data source into Spring. */
@Configuration
@EnableScheduling
@EnableConfigurationProperties(ThrottleLinkProperties.class)
public class AppConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    /**
     * SQLite allows one writer at a time, so the pool has a single connection (WAL mode + busy timeout as a
     * safety net). Redirects are served from the Caffeine cache and clicks are batched, so this is not a bottleneck.
     */
    @Bean(destroyMethod = "close")
    public HikariDataSource dataSource(ThrottleLinkProperties props) {
        Path file = Path.of(props.getDbPath()).toAbsolutePath();
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot create directory for SQLite database " + file, e);
        }
        HikariDataSource ds = new HikariDataSource();
        ds.setPoolName("throttlelink-sqlite");
        ds.setDriverClassName("org.sqlite.JDBC");
        ds.setJdbcUrl("jdbc:sqlite:" + file);
        ds.setMaximumPoolSize(1);
        ds.setMinimumIdle(1);
        ds.addDataSourceProperty("journal_mode", "WAL");
        ds.addDataSourceProperty("synchronous", "NORMAL");
        ds.addDataSourceProperty("busy_timeout", "5000");
        return ds;
    }

    @Bean
    public UrlValidator urlValidator(ThrottleLinkProperties props) {
        return new UrlValidator(props.getMaxUrlLength(), props.getValidation().isResolveDns(), InetAddress::getAllByName);
    }

    @Bean
    public RateLimiterRegistry rateLimiterRegistry(ThrottleLinkProperties props, Clock clock) {
        ThrottleLinkProperties.RateLimit cfg = props.getRateLimit();
        Map<String, RateLimitRule> routes = new LinkedHashMap<>();
        cfg.getRoutes().forEach((name, rule) -> routes.put(name, RateLimitRule.of(rule.getLimit(), rule.getWindow())));
        RateLimitRule defaultRule = RateLimitRule.of(cfg.getDefaultRule().getLimit(), cfg.getDefaultRule().getWindow());
        return new RateLimiterRegistry(cfg.getAlgorithm(), defaultRule, routes, clock, cfg.getMaxKeys());
    }
}
