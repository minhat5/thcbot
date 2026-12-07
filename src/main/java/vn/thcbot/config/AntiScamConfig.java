package vn.thcbot.config;

import java.time.Duration;
import java.util.List;
import java.util.Set;

/**
 * Immutable configuration for the Anti-Scam module loaded from {@code application.yml}.
 */
public record AntiScamConfig(
        boolean enabledByDefault,
        ThresholdsConfig thresholds,
        int strictModeOffset,
        Duration timeoutLikelyScam,
        Duration timeoutScam,
        Duration purgeWindow,
        DuplicateConfig duplicate,
        Duration newAccountAge,
        Duration newMemberAge,
        int massMentionThreshold,
        Duration blocklistRefresh,
        List<String> blocklistSources,
        Set<String> allowedDomains,
        Set<String> protectedBrands,
        List<String> scamKeywords,
        Duration logRetention
) {
    public record ThresholdsConfig(
            int suspicious,
            int likelyScam,
            int scam
    ) {
    }

    public record DuplicateConfig(
            int crossChannelCount,
            Duration crossChannelWindow,
            int sameChannelCount,
            Duration sameChannelWindow
    ) {
    }
}
