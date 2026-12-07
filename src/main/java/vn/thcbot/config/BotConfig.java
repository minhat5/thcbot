package vn.thcbot.config;

import java.util.Optional;
import java.util.OptionalLong;

/**
 * Root immutable configuration combining environment variables and YAML settings.
 */
public record BotConfig(
        String discordToken,
        OptionalLong ownerId,
        OptionalLong devGuildId,
        String databasePath,
        String logLevel,
        Optional<String> youtubeOAuthRefreshToken,
        Optional<String> youtubePoToken,
        Optional<String> youtubeVisitorData,
        Optional<String> youtubePoTokenProviderUrl,
        Optional<String> youtubeRemoteCipherUrl,
        Optional<String> youtubeRemoteCipherPassword,
        MusicConfig music,
        AntiScamConfig antiscam
) {
}
