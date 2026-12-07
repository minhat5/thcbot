package vn.thcbot.music.model;

import com.sedmelluq.discord.lavaplayer.track.AudioTrack;

import java.time.Instant;
import java.util.Optional;

/**
 * Represents one queued or currently playing track together with requester metadata.
 */
public record TrackRequest(
        AudioTrack track,
        long requesterId,
        Instant requestedAt,
        Optional<PlaylistBatch> batch
) {
    public TrackRequest withTrack(AudioTrack cloned) {
        return new TrackRequest(cloned, requesterId, requestedAt, batch);
    }
}
