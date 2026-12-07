package vn.thcbot.persistence;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import vn.thcbot.config.GuildSettings;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Cached SQLite repository for per-guild settings, whitelists, and domain allow/block lists.
 */
public final class GuildSettingsRepository {
    public enum WhitelistType {
        ROLE,
        CHANNEL
    }

    public enum DomainListType {
        ALLOW,
        BLOCK
    }

    private final Database database;
    private final Cache<Long, GuildSettings> cache;

    public GuildSettingsRepository(Database database) {
        this.database = database;
        this.cache = Caffeine.newBuilder()
                .expireAfterWrite(5, TimeUnit.MINUTES)
                .maximumSize(10_000)
                .build();
    }

    public GuildSettings get(long guildId) {
        return cache.get(guildId, this::loadFromDb);
    }

    public void updateDjRole(long guildId, Long roleId) {
        upsertSingleColumn(guildId, "dj_role_id", roleId);
    }

    public void updateDefaultVolume(long guildId, Integer volume) {
        upsertSingleColumn(guildId, "default_volume", volume);
    }

    public void updateMusicChannel(long guildId, Long channelId) {
        upsertSingleColumn(guildId, "music_channel_id", channelId);
    }

    public void updateAntiscamEnabled(long guildId, boolean enabled) {
        upsertSingleColumn(guildId, "antiscam_enabled", enabled ? 1 : 0);
    }

    public void updateModLogChannel(long guildId, Long channelId) {
        upsertSingleColumn(guildId, "mod_log_channel_id", channelId);
    }

    public void updateBanNotifyChannel(long guildId, Long channelId) {
        upsertSingleColumn(guildId, "ban_notify_channel_id", channelId);
    }

    public void updateStrictMode(long guildId, boolean strictMode) {
        upsertSingleColumn(guildId, "strict_mode", strictMode ? 1 : 0);
    }

    public void addWhitelist(long guildId, WhitelistType type, long targetId) {
        ensureGuildRow(guildId);
        try (Connection conn = database.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT OR IGNORE INTO guild_whitelist (guild_id, target_type, target_id) VALUES (?, ?, ?)")) {
            ps.setLong(1, guildId);
            ps.setString(2, type.name());
            ps.setLong(3, targetId);
            ps.executeUpdate();
            cache.invalidate(guildId);
        } catch (SQLException e) {
            throw new IllegalStateException("Lỗi lưu guild_whitelist", e);
        }
    }

    public boolean removeWhitelist(long guildId, WhitelistType type, long targetId) {
        try (Connection conn = database.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "DELETE FROM guild_whitelist WHERE guild_id = ? AND target_type = ? AND target_id = ?")) {
            ps.setLong(1, guildId);
            ps.setString(2, type.name());
            ps.setLong(3, targetId);
            int affected = ps.executeUpdate();
            cache.invalidate(guildId);
            return affected > 0;
        } catch (SQLException e) {
            throw new IllegalStateException("Lỗi xóa guild_whitelist", e);
        }
    }

    public void setDomainRule(long guildId, String domain, DomainListType type, long addedBy) {
        ensureGuildRow(guildId);
        String normalized = domain.toLowerCase(Locale.ROOT).trim();
        try (Connection conn = database.getConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     INSERT INTO guild_domain_list (guild_id, domain, list_type, added_by, created_at)
                     VALUES (?, ?, ?, ?, ?)
                     ON CONFLICT(guild_id, domain) DO UPDATE SET
                       list_type = excluded.list_type,
                       added_by = excluded.added_by,
                       created_at = excluded.created_at
                     """)) {
            ps.setLong(1, guildId);
            ps.setString(2, normalized);
            ps.setString(3, type.name());
            ps.setLong(4, addedBy);
            ps.setString(5, Instant.now().toString());
            ps.executeUpdate();
            cache.invalidate(guildId);
        } catch (SQLException e) {
            throw new IllegalStateException("Lỗi lưu guild_domain_list", e);
        }
    }

    public boolean removeDomainRule(long guildId, String domain) {
        String normalized = domain.toLowerCase(Locale.ROOT).trim();
        try (Connection conn = database.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "DELETE FROM guild_domain_list WHERE guild_id = ? AND domain = ?")) {
            ps.setLong(1, guildId);
            ps.setString(2, normalized);
            int affected = ps.executeUpdate();
            cache.invalidate(guildId);
            return affected > 0;
        } catch (SQLException e) {
            throw new IllegalStateException("Lỗi xóa guild_domain_list", e);
        }
    }

    private void upsertSingleColumn(long guildId, String column, Object value) {
        String sql = "INSERT INTO guild_settings (guild_id, " + column + ", updated_at) VALUES (?, ?, ?) "
                + "ON CONFLICT(guild_id) DO UPDATE SET " + column + " = excluded." + column
                + ", updated_at = excluded.updated_at";
        try (Connection conn = database.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, guildId);
            if (value == null) {
                ps.setNull(2, Types.INTEGER);
            } else if (value instanceof Long l) {
                ps.setLong(2, l);
            } else if (value instanceof Integer i) {
                ps.setInt(2, i);
            } else {
                ps.setObject(2, value);
            }
            ps.setString(3, Instant.now().toString());
            ps.executeUpdate();
            cache.invalidate(guildId);
        } catch (SQLException e) {
            throw new IllegalStateException("Lỗi cập nhật guild_settings." + column, e);
        }
    }

    private void ensureGuildRow(long guildId) {
        try (Connection conn = database.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT OR IGNORE INTO guild_settings (guild_id, updated_at) VALUES (?, ?)")) {
            ps.setLong(1, guildId);
            ps.setString(2, Instant.now().toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Lỗi khởi tạo guild_settings", e);
        }
    }

    private GuildSettings loadFromDb(long guildId) {
        try (Connection conn = database.getConnection()) {
            OptionalLong djRoleId = OptionalLong.empty();
            OptionalInt defaultVolume = OptionalInt.empty();
            OptionalLong musicChannelId = OptionalLong.empty();
            Optional<Boolean> antiscamEnabled = Optional.empty();
            OptionalLong modLogChannelId = OptionalLong.empty();
            OptionalLong banNotifyChannelId = OptionalLong.empty();
            boolean strictMode = false;
            OptionalInt suspicious = OptionalInt.empty();
            OptionalInt likelyScam = OptionalInt.empty();
            OptionalInt scam = OptionalInt.empty();
            Optional<Duration> timeoutLikely = Optional.empty();
            Optional<Duration> timeoutScam = Optional.empty();

            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT dj_role_id, default_volume, music_channel_id, antiscam_enabled,
                           mod_log_channel_id, ban_notify_channel_id, strict_mode, suspicious_threshold,
                           likely_scam_threshold, scam_threshold,
                           timeout_likely_scam_sec, timeout_scam_sec
                    FROM guild_settings WHERE guild_id = ?
                    """)) {
                ps.setLong(1, guildId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        djRoleId = readOptionalLong(rs, "dj_role_id");
                        defaultVolume = readOptionalInt(rs, "default_volume");
                        musicChannelId = readOptionalLong(rs, "music_channel_id");
                        OptionalInt enabledInt = readOptionalInt(rs, "antiscam_enabled");
                        if (enabledInt.isPresent()) {
                            antiscamEnabled = Optional.of(enabledInt.getAsInt() != 0);
                        }
                        modLogChannelId = readOptionalLong(rs, "mod_log_channel_id");
                        banNotifyChannelId = readOptionalLong(rs, "ban_notify_channel_id");
                        strictMode = readOptionalInt(rs, "strict_mode").orElse(0) != 0;
                        suspicious = readOptionalInt(rs, "suspicious_threshold");
                        likelyScam = readOptionalInt(rs, "likely_scam_threshold");
                        scam = readOptionalInt(rs, "scam_threshold");
                        OptionalInt tLikely = readOptionalInt(rs, "timeout_likely_scam_sec");
                        if (tLikely.isPresent()) {
                            timeoutLikely = Optional.of(Duration.ofSeconds(tLikely.getAsInt()));
                        }
                        OptionalInt tScam = readOptionalInt(rs, "timeout_scam_sec");
                        if (tScam.isPresent()) {
                            timeoutScam = Optional.of(Duration.ofSeconds(tScam.getAsInt()));
                        }
                    }
                }
            }

            Set<Long> roleIds = new LinkedHashSet<>();
            Set<Long> channelIds = new LinkedHashSet<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT target_type, target_id FROM guild_whitelist WHERE guild_id = ?")) {
                ps.setLong(1, guildId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String type = rs.getString("target_type");
                        long id = rs.getLong("target_id");
                        if ("ROLE".equals(type)) {
                            roleIds.add(id);
                        } else if ("CHANNEL".equals(type)) {
                            channelIds.add(id);
                        }
                    }
                }
            }

            Set<String> allowedDomains = new LinkedHashSet<>();
            Set<String> blockedDomains = new LinkedHashSet<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT domain, list_type FROM guild_domain_list WHERE guild_id = ?")) {
                ps.setLong(1, guildId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String domain = rs.getString("domain");
                        String type = rs.getString("list_type");
                        if ("ALLOW".equals(type)) {
                            allowedDomains.add(domain);
                        } else if ("BLOCK".equals(type)) {
                            blockedDomains.add(domain);
                        }
                    }
                }
            }

            return new GuildSettings(
                    guildId,
                    djRoleId,
                    defaultVolume,
                    musicChannelId,
                    antiscamEnabled,
                    modLogChannelId,
                    banNotifyChannelId,
                    strictMode,
                    suspicious,
                    likelyScam,
                    scam,
                    timeoutLikely,
                    timeoutScam,
                    Set.copyOf(roleIds),
                    Set.copyOf(channelIds),
                    Set.copyOf(allowedDomains),
                    Set.copyOf(blockedDomains)
            );
        } catch (SQLException e) {
            throw new IllegalStateException("Lỗi đọc guild_settings cho guild " + guildId, e);
        }
    }

    private static OptionalLong readOptionalLong(ResultSet rs, String col) throws SQLException {
        long val = rs.getLong(col);
        return rs.wasNull() ? OptionalLong.empty() : OptionalLong.of(val);
    }

    private static OptionalInt readOptionalInt(ResultSet rs, String col) throws SQLException {
        int val = rs.getInt(col);
        return rs.wasNull() ? OptionalInt.empty() : OptionalInt.of(val);
    }
}
