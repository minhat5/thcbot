package vn.thcbot.music.source;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.sedmelluq.discord.lavaplayer.track.AudioTrack;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackInfo;
import vn.thcbot.config.MusicConfig;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * In-memory Caffeine caches for YouTube search results, track metadata, and playlist metadata.
 * Stream URLs are never cached because they expire quickly and are IP-bound.
 */
public final class SearchCache {
    public record CachedTrackMetadata(
            String identifier,
            String title,
            String author,
            long lengthMs,
            boolean stream,
            String uri,
            String artworkUrl
    ) {
        public static CachedTrackMetadata from(AudioTrack track) {
            AudioTrackInfo info = track.getInfo();
            return new CachedTrackMetadata(
                    info.identifier,
                    info.title,
                    info.author,
                    info.length,
                    info.isStream,
                    info.uri,
                    info.artworkUrl
            );
        }
    }

    public record CachedPlaylist(
            String playlistId,
            String name,
            List<AudioTrack> tracks
    ) {
        public List<AudioTrack> cloneTracks() {
            return tracks.stream().map(AudioTrack::makeClone).toList();
        }
    }

    private final Cache<String, List<AudioTrack>> searchResults;
    private final Cache<String, CachedTrackMetadata> trackMetadata;
    private final Cache<String, CachedPlaylist> playlists;
    private final AtomicLong searchHits = new AtomicLong();
    private final AtomicLong searchMisses = new AtomicLong();

    public SearchCache(MusicConfig cfg) {
        this.searchResults = Caffeine.newBuilder()
                .expireAfterWrite(cfg.youtube().searchCacheTtl().toMillis(), TimeUnit.MILLISECONDS)
                .maximumSize(cfg.youtube().searchCacheSize())
                .build();
        this.trackMetadata = Caffeine.newBuilder()
                .expireAfterWrite(cfg.youtube().metadataCacheTtl().toMillis(), TimeUnit.MILLISECONDS)
                .maximumSize(20_000)
                .build();
        this.playlists = Caffeine.newBuilder()
                .expireAfterWrite(cfg.playlistCacheTtl().toMillis(), TimeUnit.MILLISECONDS)
                .maximumSize(200)
                .build();
    }

    public Optional<List<AudioTrack>> getSearch(String normalizedQuery) {
        List<AudioTrack> found = searchResults.getIfPresent(normalizedQuery);
        if (found != null) {
            searchHits.incrementAndGet();
            return Optional.of(found.stream().map(AudioTrack::makeClone).toList());
        }
        searchMisses.incrementAndGet();
        return Optional.empty();
    }

    public void putSearch(String normalizedQuery, List<AudioTrack> tracks) {
        List<AudioTrack> clones = tracks.stream().map(AudioTrack::makeClone).toList();
        searchResults.put(normalizedQuery, clones);
        for (AudioTrack t : clones) {
            putMetadata(t);
        }
    }

    public void putMetadata(AudioTrack track) {
        if (track != null && track.getIdentifier() != null) {
            trackMetadata.put(track.getIdentifier(), CachedTrackMetadata.from(track));
        }
    }

    public Optional<CachedTrackMetadata> getMetadata(String identifier) {
        return Optional.ofNullable(trackMetadata.getIfPresent(identifier));
    }

    public Optional<CachedPlaylist> getPlaylist(String playlistId) {
        CachedPlaylist found = playlists.getIfPresent(playlistId);
        return Optional.ofNullable(found);
    }

    public void putPlaylist(String playlistId, String name, List<AudioTrack> tracks) {
        List<AudioTrack> clones = tracks.stream().map(AudioTrack::makeClone).toList();
        playlists.put(playlistId, new CachedPlaylist(playlistId, name, clones));
        for (AudioTrack t : clones) {
            putMetadata(t);
        }
    }

    public double searchHitRate() {
        long hits = searchHits.get();
        long total = hits + searchMisses.get();
        return total == 0 ? 0.0 : (double) hits / total;
    }

    public long searchHits() {
        return searchHits.get();
    }

    public long searchMisses() {
        return searchMisses.get();
    }
}
