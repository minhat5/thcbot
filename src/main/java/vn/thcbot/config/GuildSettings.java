package vn.thcbot.config;

import java.time.Duration;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;

/**
 * Per-guild overrides stored in SQLite. Nullable fields fall back to global defaults in {@link BotConfig}.
 */
public record GuildSettings(
        long guildId,
        OptionalLong djRoleId,
        OptionalInt defaultVolume,
        OptionalLong musicChannelId,
        Optional<Boolean> antiscamEnabled,
        OptionalLong modLogChannelId,
        OptionalLong banNotifyChannelId,
        boolean strictMode,
        OptionalInt suspiciousThreshold,
        OptionalInt likelyScamThreshold,
        OptionalInt scamThreshold,
        Optional<Duration> timeoutLikelyScam,
        Optional<Duration> timeoutScam,
        Set<Long> whitelistRoleIds,
        Set<Long> ignoredChannelIds,
        Set<String> allowedDomains,
        Set<String> blockedDomains
) {
    public static GuildSettings defaults(long guildId) {
        return new GuildSettings(
                guildId,
                OptionalLong.empty(),
                OptionalInt.empty(),
                OptionalLong.empty(),
                Optional.empty(),
                OptionalLong.empty(),
                OptionalLong.empty(),
                false,
                OptionalInt.empty(),
                OptionalInt.empty(),
                OptionalInt.empty(),
                Optional.empty(),
                Optional.empty(),
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of()
        );
    }

    public int effectiveVolume(MusicConfig music) {
        return defaultVolume.orElse(music.defaultVolume());
    }

    public boolean isAntiscamEnabled(AntiScamConfig cfg) {
        return antiscamEnabled.orElse(cfg.enabledByDefault());
    }

    public int effectiveSuspiciousThreshold(AntiScamConfig cfg) {
        int base = suspiciousThreshold.orElse(cfg.thresholds().suspicious());
        return Math.max(1, strictMode ? base - cfg.strictModeOffset() : base);
    }

    public int effectiveLikelyScamThreshold(AntiScamConfig cfg) {
        int base = likelyScamThreshold.orElse(cfg.thresholds().likelyScam());
        return Math.max(1, strictMode ? base - cfg.strictModeOffset() : base);
    }

    public int effectiveScamThreshold(AntiScamConfig cfg) {
        int base = scamThreshold.orElse(cfg.thresholds().scam());
        return Math.max(1, strictMode ? base - cfg.strictModeOffset() : base);
    }

    public Duration effectiveTimeoutLikelyScam(AntiScamConfig cfg) {
        return timeoutLikelyScam.orElse(cfg.timeoutLikelyScam());
    }

    public Duration effectiveTimeoutScam(AntiScamConfig cfg) {
        return timeoutScam.orElse(cfg.timeoutScam());
    }
}
