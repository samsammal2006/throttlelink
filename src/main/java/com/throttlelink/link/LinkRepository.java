package com.throttlelink.link;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.sql.DataSource;

import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

/** SQLite backed storage for links and per-day click counters. Creates its schema on start-up. */
@Component
public class LinkRepository {

    /** A link together with its lifetime click total. */
    public record LinkRow(Link link, long clicks) {
    }

    /** {@code count} clicks on {@code code} during UTC day {@code day}. */
    public record ClickDelta(String code, LocalDate day, long count) {
    }

    private static final RowMapper<Link> LINK_MAPPER = (rs, rowNum) -> {
        long expires = rs.getLong("expires_at");
        boolean noExpiry = rs.wasNull();
        return new Link(
                rs.getString("code"),
                rs.getString("url"),
                Instant.ofEpochMilli(rs.getLong("created_at")),
                noExpiry ? null : Instant.ofEpochMilli(expires));
    };

    private final JdbcTemplate jdbc;

    public LinkRepository(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE IF NOT EXISTS links ("
                + "code TEXT PRIMARY KEY, "
                + "url TEXT NOT NULL, "
                + "created_at INTEGER NOT NULL, "
                + "expires_at INTEGER, "
                + "clicks INTEGER NOT NULL DEFAULT 0)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS click_daily ("
                + "code TEXT NOT NULL, "
                + "day TEXT NOT NULL, "
                + "clicks INTEGER NOT NULL, "
                + "PRIMARY KEY (code, day))");
    }

    /**
     * Inserts the link unless the code is taken. Uses INSERT OR IGNORE and the update count instead of catching
     * constraint exceptions, so collision detection is atomic and independent of exception translation.
     *
     * @return true if inserted, false if the code already exists
     */
    public boolean insertIfAbsent(Link link) {
        Object[] args = {
                link.code(),
                link.url(),
                link.createdAt().toEpochMilli(),
                link.expiresAt() == null ? null : link.expiresAt().toEpochMilli()
        };
        int[] types = {Types.VARCHAR, Types.VARCHAR, Types.BIGINT, Types.BIGINT};
        return jdbc.update("INSERT OR IGNORE INTO links (code, url, created_at, expires_at) VALUES (?, ?, ?, ?)",
                args, types) == 1;
    }

    public Optional<Link> find(String code) {
        List<Link> rows = jdbc.query(
                "SELECT code, url, created_at, expires_at FROM links WHERE code = ?", LINK_MAPPER, code);
        return rows.stream().findFirst();
    }

    public Optional<LinkRow> findWithClicks(String code) {
        List<LinkRow> rows = jdbc.query(
                "SELECT code, url, created_at, expires_at, clicks FROM links WHERE code = ?",
                (rs, rowNum) -> new LinkRow(LINK_MAPPER.mapRow(rs, rowNum), rs.getLong("clicks")), code);
        return rows.stream().findFirst();
    }

    /** The most recent {@code limit} days that have clicks, oldest first. */
    public List<LinkStats.DailyClicks> dailyClicks(String code, int limit) {
        return jdbc.query(
                "SELECT day, clicks FROM (SELECT day, clicks FROM click_daily WHERE code = ? "
                        + "ORDER BY day DESC LIMIT ?) ORDER BY day ASC",
                (rs, rowNum) -> new LinkStats.DailyClicks(LocalDate.parse(rs.getString("day")), rs.getLong("clicks")),
                code, limit);
    }

    /** Applies a batch of click increments atomically (one transaction). */
    public void applyClicks(List<ClickDelta> deltas) {
        if (deltas.isEmpty()) {
            return;
        }
        Map<String, Long> totals = new HashMap<>();
        for (ClickDelta d : deltas) {
            totals.merge(d.code(), d.count(), Long::sum);
        }
        jdbc.execute((ConnectionCallback<Void>) con -> {
            boolean previousAutoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                writeDaily(con, deltas);
                writeTotals(con, totals);
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            } finally {
                con.setAutoCommit(previousAutoCommit);
            }
            return null;
        });
    }

    private static void writeDaily(Connection con, List<ClickDelta> deltas) throws SQLException {
        String sql = "INSERT INTO click_daily (code, day, clicks) VALUES (?, ?, ?) "
                + "ON CONFLICT(code, day) DO UPDATE SET clicks = clicks + excluded.clicks";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (ClickDelta d : deltas) {
                ps.setString(1, d.code());
                ps.setString(2, d.day().toString());
                ps.setLong(3, d.count());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private static void writeTotals(Connection con, Map<String, Long> totals) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("UPDATE links SET clicks = clicks + ? WHERE code = ?")) {
            for (Map.Entry<String, Long> e : totals.entrySet()) {
                ps.setLong(1, e.getValue());
                ps.setString(2, e.getKey());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }
}
