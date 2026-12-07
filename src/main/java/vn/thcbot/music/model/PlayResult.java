package vn.thcbot.music.model;

import com.sedmelluq.discord.lavaplayer.track.AudioTrack;

import java.util.Optional;

/**
 * Result of executing {@code /play} or importing a playlist.
 */
public sealed interface PlayResult {
    record TrackAdded(
            AudioTrack track,
            boolean startedImmediately,
            int queuePosition,
            boolean usedFallback,
            Optional<String> notice
    ) implements PlayResult {
    }

    record VideoWithPlaylistOffer(
            AudioTrack track,
            boolean startedImmediately,
            int queuePosition,
            PlaylistOffer offer
    ) implements PlayResult {
    }

    record PlaylistAdded(
            PlaylistBatch batch,
            AudioTrack firstTrack,
            boolean startedImmediately,
            int addedCount,
            long totalDurationMs,
            int skippedUnavailable,
            int skippedTooLong,
            int skippedDuplicate,
            int skippedQueueLimit
    ) implements PlayResult {
    }
}
