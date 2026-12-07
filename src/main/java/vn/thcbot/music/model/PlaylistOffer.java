package vn.thcbot.music.model;

import java.time.Instant;

/**
 * Pending button offer allowing a user who played a video-in-playlist URL to import the whole playlist.
 */
public record PlaylistOffer(
        String offerId,
        long guildId,
        long userId,
        String playlistUrl,
        String playlistId,
        String alreadyAddedVideoId,
        Instant expiresAt
) {
    public boolean isExpired(Instant now) {
        return now.isAfter(expiresAt);
    }
}
