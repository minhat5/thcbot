package vn.thcbot.music.source;

import com.sedmelluq.discord.lavaplayer.player.AudioLoadResultHandler;
import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.tools.FriendlyException;
import com.sedmelluq.discord.lavaplayer.track.AudioPlaylist;
import com.sedmelluq.discord.lavaplayer.track.AudioTrack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.thcbot.common.Messages;
import vn.thcbot.common.RateLimiter;
import vn.thcbot.common.SourceUnavailableException;
import vn.thcbot.common.UserFacingException;
import vn.thcbot.config.MusicConfig;
import vn.thcbot.music.model.QueryClassifier;
import vn.thcbot.music.model.QueryClassifier.ClassifiedQuery;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Coordinates track/playlist loading with query classification, caching, in-flight deduplication,
 * global rate limiting, and circuit-breaker fallback.
 */
public final class TrackLoader {
    private static final Logger log = LoggerFactory.getLogger(TrackLoader.class);

    public record LoadedResult(
            ClassifiedQuery classified,
            List<AudioTrack> tracks,
            Optional<String> playlistName,
            boolean playlist,
            boolean usedFallback
    ) {
    }

    private final AudioPlayerManager playerManager;
    private final SearchCache cache;
    private final SourceHealthMonitor healthMonitor;
    private final RateLimiter globalRateLimiter;
    private final MusicConfig config;
    private final Messages messages;
    private final ConcurrentHashMap<String, CompletableFuture<LoadedResult>> inFlight = new ConcurrentHashMap<>();

    public TrackLoader(
            AudioPlayerManager playerManager,
            SearchCache cache,
            SourceHealthMonitor healthMonitor,
            MusicConfig config,
            Messages messages
    ) {
        this.playerManager = playerManager;
        this.cache = cache;
        this.healthMonitor = healthMonitor;
        this.config = config;
        this.messages = messages;
        this.globalRateLimiter = new RateLimiter(
                config.youtube().globalRateLimitPerSec(),
                config.youtube().globalRateLimitBurst()
        );
    }

    public CompletableFuture<LoadedResult> load(String rawQuery) {
        ClassifiedQuery classified = QueryClassifier.classify(rawQuery, config);

        switch (classified) {
            case ClassifiedQuery.RejectedUrl r ->
                    throw new UserFacingException(messages.get(r.messageKey()));
            case ClassifiedQuery.PrivateSystemPlaylist ignored ->
                    throw new UserFacingException(messages.get("music.error.private_playlist"));
            case ClassifiedQuery.SearchQuery s -> {
                if (s.normalizedQuery().isBlank()) {
                    throw new UserFacingException(messages.get("music.error.no_matches", ""));
                }
                return loadSearchWithCache(s, false);
            }
            case ClassifiedQuery.PlaylistUrl p -> {
                return loadPlaylistWithCache(p);
            }
            case ClassifiedQuery.SingleVideo v -> {
                return deduplicatedLoad("yt:video:" + v.videoId(), v.normalizedUrl(), classified, true, false);
            }
            case ClassifiedQuery.VideoInPlaylist vp -> {
                return deduplicatedLoad("yt:video:" + vp.videoId(), vp.videoUrl(), classified, true, false);
            }
            case ClassifiedQuery.MixVideoOnly mv -> {
                return deduplicatedLoad("yt:video:" + mv.videoId(), mv.videoUrl(), classified, true, false);
            }
            case ClassifiedQuery.ExternalUrl ext -> {
                return deduplicatedLoad("ext:" + ext.url(), ext.url(), classified, false, false);
            }
            case ClassifiedQuery.DirectHttpUrl http -> {
                return deduplicatedLoad("http:" + http.url(), http.url(), classified, false, false);
            }
        }
    }

    public CompletableFuture<LoadedResult> loadPlaylistByUrl(String playlistUrl, String playlistId) {
        ClassifiedQuery.PlaylistUrl p = new ClassifiedQuery.PlaylistUrl(playlistUrl, playlistId);
        return loadPlaylistWithCache(p);
    }

    public CompletableFuture<List<AudioTrack>> searchTop5(String rawQuery) {
        String normalized = QueryClassifier.normalizeSearch(rawQuery);
        if (normalized.isBlank()) {
            throw new UserFacingException(messages.get("music.error.no_matches", ""));
        }
        return loadSearchWithCache(new ClassifiedQuery.SearchQuery(normalized), true)
                .thenApply(res -> res.tracks().stream().limit(5).toList());
    }

    private CompletableFuture<LoadedResult> loadSearchWithCache(ClassifiedQuery.SearchQuery s, boolean top5) {
        Optional<List<AudioTrack>> cached = cache.getSearch(s.normalizedQuery());
        if (cached.isPresent() && !cached.get().isEmpty()) {
            List<AudioTrack> list = top5 ? cached.get() : List.of(cached.get().getFirst());
            return CompletableFuture.completedFuture(new LoadedResult(s, list, Optional.empty(), false, false));
        }

        if (!healthMonitor.allowRequest()) {
            Optional<String> fallbackPrefix = config.youtube().fallbackSearch();
            if (fallbackPrefix.isPresent()) {
                String fallbackId = fallbackPrefix.get() + ":" + s.normalizedQuery();
                return deduplicatedLoad("fb:" + fallbackId, fallbackId, s, false, true);
            }
            return CompletableFuture.failedFuture(
                    new SourceUnavailableException(messages.get("music.error.youtube_blocked")));
        }

        String identifier = "ytsearch:" + s.normalizedQuery();
        return deduplicatedLoad("search:" + s.normalizedQuery(), identifier, s, true, false)
                .thenApply(res -> {
                    if (!res.tracks().isEmpty()) {
                        cache.putSearch(s.normalizedQuery(), res.tracks());
                    }
                    List<AudioTrack> selected = top5 ? res.tracks() : List.of(res.tracks().getFirst());
                    return new LoadedResult(s, selected, Optional.empty(), false, res.usedFallback());
                });
    }

    private CompletableFuture<LoadedResult> loadPlaylistWithCache(ClassifiedQuery.PlaylistUrl p) {
        Optional<SearchCache.CachedPlaylist> cached = cache.getPlaylist(p.playlistId());
        if (cached.isPresent()) {
            SearchCache.CachedPlaylist cp = cached.get();
            return CompletableFuture.completedFuture(
                    new LoadedResult(p, cp.cloneTracks(), Optional.ofNullable(cp.name()), true, false));
        }
        return deduplicatedLoad("yt:playlist:" + p.playlistId(), p.playlistUrl(), p, true, false)
                .thenApply(res -> {
                    if (!res.tracks().isEmpty()) {
                        cache.putPlaylist(p.playlistId(), res.playlistName().orElse("Playlist"), res.tracks());
                    }
                    return res;
                });
    }

    private CompletableFuture<LoadedResult> deduplicatedLoad(
            String dedupeKey,
            String identifier,
            ClassifiedQuery classified,
            boolean isYoutube,
            boolean usedFallback
    ) {
        return inFlight.computeIfAbsent(dedupeKey, k -> {
            CompletableFuture<LoadedResult> future = executeLoad(identifier, classified, isYoutube, usedFallback);
            future.whenComplete((ok, err) -> inFlight.remove(k));
            return future;
        });
    }

    private CompletableFuture<LoadedResult> executeLoad(
            String identifier,
            ClassifiedQuery classified,
            boolean isYoutube,
            boolean usedFallback
    ) {
        if (isYoutube) {
            if (!healthMonitor.allowRequest()) {
                return CompletableFuture.failedFuture(
                        new SourceUnavailableException(messages.get("music.error.youtube_blocked")));
            }
            if (!globalRateLimiter.tryAcquire()) {
                return CompletableFuture.failedFuture(
                        new UserFacingException("Bot đang nhận quá nhiều yêu cầu YouTube, vui lòng thử lại sau vài giây."));
            }
        }

        CompletableFuture<LoadedResult> future = new CompletableFuture<>();
        playerManager.loadItem(identifier, new AudioLoadResultHandler() {
            @Override
            public void trackLoaded(AudioTrack track) {
                if (isYoutube) {
                    healthMonitor.recordSuccess();
                    cache.putMetadata(track);
                }
                future.complete(new LoadedResult(classified, List.of(track), Optional.empty(), false, usedFallback));
            }

            @Override
            public void playlistLoaded(AudioPlaylist playlist) {
                if (isYoutube) {
                    healthMonitor.recordSuccess();
                }
                List<AudioTrack> tracks = playlist.getTracks();
                if (tracks == null || tracks.isEmpty()) {
                    String msgKey = playlist.isSearchResult()
                            ? "music.error.no_matches"
                            : "music.error.playlist_empty";
                    future.completeExceptionally(new UserFacingException(messages.get(msgKey, identifier)));
                    return;
                }
                if (playlist.isSearchResult()) {
                    future.complete(new LoadedResult(classified, tracks, Optional.empty(), false, usedFallback));
                } else {
                    String plName = playlist.getName() != null && !playlist.getName().isBlank()
                            ? playlist.getName()
                            : "Playlist";
                    future.complete(new LoadedResult(classified, tracks, Optional.of(plName), true, usedFallback));
                }
            }

            @Override
            public void noMatches() {
                String msgKey = classified instanceof ClassifiedQuery.PlaylistUrl
                        ? "music.error.playlist_not_found"
                        : "music.error.no_matches";
                future.completeExceptionally(new UserFacingException(messages.get(msgKey, identifier)));
            }

            @Override
            public void loadFailed(FriendlyException exception) {
                if (isYoutube) {
                    healthMonitor.recordFailure(exception);
                    if (SourceHealthMonitor.isBlockError(exception)) {
                        log.warn("YouTube từ chối/chặn request '{}': {}", identifier, exception.getMessage());
                        future.completeExceptionally(
                                new SourceUnavailableException(messages.get("music.error.youtube_blocked"), exception));
                        return;
                    }
                }
                String reason = exception.getMessage() != null ? exception.getMessage() : "Unknown error";
                future.completeExceptionally(new UserFacingException(messages.get("music.error.load_failed", reason)));
            }
        });
        return future;
    }
}
