package vn.thcbot.music.model;

import java.util.List;
import java.util.Optional;

/**
 * Immutable snapshot of a guild's player and queue state for UI rendering.
 */
public record QueueSnapshot(
        Optional<TrackRequest> current,
        List<TrackRequest> upcoming,
        LoopMode loopMode,
        int volume,
        boolean paused
) {
}
