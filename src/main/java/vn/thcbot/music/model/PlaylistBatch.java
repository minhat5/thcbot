package vn.thcbot.music.model;

/**
 * Groups tracks imported together from a single playlist URL so they can be displayed and removed as a unit.
 */
public record PlaylistBatch(
        String batchId,
        String playlistName,
        String sourceUrl,
        int totalTracks
) {
}
