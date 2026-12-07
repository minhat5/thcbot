package vn.thcbot.config;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Immutable configuration for the Music module loaded from {@code application.yml}.
 */
public record MusicConfig(
        int maxQueueSize,
        int maxUserTracks,
        int maxPlaylistSize,
        int maxUserPlaylists,
        Duration playlistCooldown,
        Duration playlistCacheTtl,
        Duration addPlaylistButtonTimeout,
        boolean allowMixPlaylist,
        Set<String> allowedSources,
        boolean allowHttpSource,
        Duration maxTrackDuration,
        boolean allowLivestream,
        int defaultVolume,
        Duration idleTimeout,
        Duration emptyChannelTimeout,
        Duration pausedTimeout,
        double voteSkipRatio,
        Duration commandCooldown,
        YoutubeConfig youtube
) {
    public record YoutubeConfig(
            List<String> clients,
            boolean oauthEnabled,
            Duration poTokenRefreshInterval,
            Duration searchCacheTtl,
            int searchCacheSize,
            Duration metadataCacheTtl,
            double globalRateLimitPerSec,
            int globalRateLimitBurst,
            CircuitBreakerConfig circuitBreaker,
            Optional<String> fallbackSearch
    ) {
    }

    public record CircuitBreakerConfig(
            int failureThreshold,
            Duration window,
            Duration initialBackoff,
            Duration maxBackoff
    ) {
    }
}
