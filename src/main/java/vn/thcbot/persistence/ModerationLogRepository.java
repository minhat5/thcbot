package vn.thcbot.persistence;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;

/**
 * Persists anti-scam moderation logs (metadata + defanged short snippet) and prunes old entries.
 */
public final class ModerationLogRepository {
    public record Entry(
            long guildId,
            long userId,
            long channelId,
            String ruleIds,
            int score,
            String severity,
            String action,
            String domains,
            String contentSnippet,
            Instant createdAt
    ) {
    }

    public record Stats24h(int suspicious, int likelyScam, int scam) {
        public int total() {
            return suspicious + likelyScam + scam;
        }
    }

    private final Database database;

    public ModerationLogRepository(Database database) {
        this.database = database;
    }

    public void insert(Entry entry) {
        try (Connection conn = database.getConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     INSERT INTO moderation_log
                     (guild_id, user_id, channel_id, rule_ids, score, severity, action, domains, content_snippet, created_at)
                     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                     """)) {
            ps.setLong(1, entry.guildId());
            ps.setLong(2, entry.userId());
            ps.setLong(3, entry.channelId());
            ps.setString(4, entry.ruleIds());
            ps.setInt(5, entry.score());
            ps.setString(6, entry.severity());
            ps.setString(7, entry.action());
            ps.setString(8, entry.domains());
            ps.setString(9, entry.contentSnippet());
            ps.setString(10, entry.createdAt().toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Lỗi ghi moderation_log", e);
        }
    }

    public Stats24h countLast24Hours(long guildId) {
        String cutoff = Instant.now().minus(24, ChronoUnit.HOURS).toString();
        Map<String, Integer> counts = new HashMap<>();
        try (Connection conn = database.getConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT severity, COUNT(*) AS cnt
                     FROM moderation_log
                     WHERE guild_id = ? AND created_at >= ?
                     GROUP BY severity
                     """)) {
            ps.setLong(1, guildId);
            ps.setString(2, cutoff);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    counts.put(rs.getString("severity"), rs.getInt("cnt"));
                }
            }
            return new Stats24h(
                    counts.getOrDefault("SUSPICIOUS", 0),
                    counts.getOrDefault("LIKELY_SCAM", 0),
                    counts.getOrDefault("SCAM", 0)
            );
        } catch (SQLException e) {
            throw new IllegalStateException("Lỗi thống kê moderation_log", e);
        }
    }

    public int countAllLast24Hours() {
        String cutoff = Instant.now().minus(24, ChronoUnit.HOURS).toString();
        try (Connection conn = database.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT COUNT(*) FROM moderation_log WHERE created_at >= ?")) {
            ps.setString(1, cutoff);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Lỗi thống kê moderation_log toàn cục", e);
        }
    }

    public int pruneOlderThan(Instant cutoff) {
        try (Connection conn = database.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "DELETE FROM moderation_log WHERE created_at < ?")) {
            ps.setString(1, cutoff.toString());
            return ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Lỗi dọn dẹp moderation_log", e);
        }
    }
}
