package vn.thcbot.music;

import com.sedmelluq.discord.lavaplayer.player.AudioPlayer;
import com.sedmelluq.discord.lavaplayer.player.event.AudioEventAdapter;
import com.sedmelluq.discord.lavaplayer.tools.FriendlyException;
import com.sedmelluq.discord.lavaplayer.track.AudioTrack;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackEndReason;
import vn.thcbot.common.Messages;
import vn.thcbot.common.TimeFormat;
import vn.thcbot.common.UserFacingException;
import vn.thcbot.config.MusicConfig;
import vn.thcbot.music.model.LoopMode;
import vn.thcbot.music.model.PlaylistBatch;
import vn.thcbot.music.model.QueueSnapshot;
import vn.thcbot.music.model.TrackRequest;
import vn.thcbot.music.source.SourceHealthMonitor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Thread-safe track queue, loop controller, vote-skip tracker, and Lavaplayer event handler for a guild.
 * All public methods return snapshots/copies so internal queue state is never leaked.
 */
public final class TrackScheduler extends AudioEventAdapter {
    public interface Listener {
        void onTrackStarted(TrackRequest request);

        void onQueueIdle();

        void onTrackError(AudioTrack track, FriendlyException exception, boolean stoppedDueToConsecutiveFailures);
    }

    public record EnqueueSingleResult(boolean startedImmediately, int queuePosition) {
    }

    public record BatchEnqueueStats(
            PlaylistBatch batch,
            AudioTrack firstTrack,
            boolean startedImmediately,
            int addedCount,
            long totalDurationMs,
            int skippedUnavailable,
            int skippedTooLong,
            int skippedDuplicate,
            int skippedQueueLimit
    ) {
    }

    public record RemoveResult(int removedCount, Optional<String> titleOrPlaylistName, boolean playlistScope) {
    }

    public record SkipVoteResult(boolean skippedNow, int currentVotes, int requiredVotes, String trackTitle) {
    }

    private final AudioPlayer player;
    private final MusicConfig config;
    private final Messages messages;
    private final SourceHealthMonitor healthMonitor;
    private final Listener listener;

    private final LinkedList<TrackRequest> queue = new LinkedList<>();
    private final Set<Long> skipVotes = new HashSet<>();
    private TrackRequest current;
    private LoopMode loopMode = LoopMode.OFF;
    private int consecutiveFailures = 0;

    public TrackScheduler(
            AudioPlayer player,
            MusicConfig config,
            Messages messages,
            SourceHealthMonitor healthMonitor,
            Listener listener
    ) {
        this.player = player;
        this.config = config;
        this.messages = messages;
        this.healthMonitor = healthMonitor;
        this.listener = listener;
    }

    public synchronized EnqueueSingleResult enqueueSingle(
            AudioTrack track,
            long requesterId,
            boolean playNext
    ) {
        validateTrackDuration(track);

        if (current != null) {
            if (queue.size() >= config.maxQueueSize()) {
                throw new UserFacingException(messages.get("music.error.queue_full", queue.size(), config.maxQueueSize()));
            }
            long userLooseTracks = queue.stream()
                    .filter(r -> r.requesterId() == requesterId && r.batch().isEmpty())
                    .count();
            if (userLooseTracks >= config.maxUserTracks()) {
                throw new UserFacingException(messages.get("music.error.user_track_limit", config.maxUserTracks()));
            }
            if (isDuplicateInNext10(track.getIdentifier())) {
                throw new UserFacingException(messages.get("music.error.duplicate_track"));
            }
        }

        TrackRequest req = new TrackRequest(track, requesterId, Instant.now(), Optional.empty());
        if (current == null) {
            startTrack(req);
            return new EnqueueSingleResult(true, 0);
        }
        if (playNext) {
            queue.addFirst(req);
            return new EnqueueSingleResult(false, 1);
        } else {
            queue.addLast(req);
            return new EnqueueSingleResult(false, queue.size());
        }
    }

    public synchronized BatchEnqueueStats enqueuePlaylistBatch(
            List<AudioTrack> rawTracks,
            long requesterId,
            String playlistName,
            String sourceUrl,
            boolean shuffle,
            boolean playNext,
            Optional<String> skipVideoId
    ) {
        long activeUserPlaylists = countActiveUserPlaylists(requesterId);
        if (activeUserPlaylists >= config.maxUserPlaylists()) {
            throw new UserFacingException(messages.get("music.error.user_playlist_limit", config.maxUserPlaylists()));
        }

        int freeSlots = (current == null ? 1 : 0) + Math.max(0, config.maxQueueSize() - queue.size());
        if (freeSlots <= 0) {
            throw new UserFacingException(messages.get("music.error.queue_full", queue.size(), config.maxQueueSize()));
        }

        int skippedUnavailable = 0;
        int skippedTooLong = 0;
        int skippedDuplicate = 0;

        Set<String> seenIds = new HashSet<>();
        skipVideoId.ifPresent(seenIds::add);
        List<AudioTrack> candidates = new ArrayList<>();
        long maxDurationMs = config.maxTrackDuration().toMillis();

        for (AudioTrack track : rawTracks) {
            if (track == null || track.getInfo() == null || track.getIdentifier() == null) {
                skippedUnavailable++;
                continue;
            }
            if (!track.getInfo().isStream && track.getDuration() > maxDurationMs) {
                skippedTooLong++;
                continue;
            }
            if (!seenIds.add(track.getIdentifier())) {
                skippedDuplicate++;
                continue;
            }
            candidates.add(track);
        }

        if (candidates.isEmpty()) {
            throw new UserFacingException(messages.get("music.error.playlist_empty"));
        }

        if (shuffle) {
            Collections.shuffle(candidates);
        }

        int cap = Math.min(config.maxPlaylistSize(), freeSlots);
        int skippedQueueLimit = Math.max(0, candidates.size() - cap);
        List<AudioTrack> accepted = candidates.subList(0, Math.min(cap, candidates.size()));

        long totalDurationMs = accepted.stream()
                .filter(t -> !t.getInfo().isStream && t.getDuration() > 0)
                .mapToLong(AudioTrack::getDuration)
                .sum();

        PlaylistBatch batch = new PlaylistBatch(
                UUID.randomUUID().toString(),
                playlistName,
                sourceUrl,
                accepted.size()
        );

        Instant now = Instant.now();
        List<TrackRequest> requests = accepted.stream()
                .map(t -> new TrackRequest(t, requesterId, now, Optional.of(batch)))
                .toList();

        boolean startedImmediately = false;
        if (current == null) {
            startedImmediately = true;
            TrackRequest first = requests.getFirst();
            List<TrackRequest> rest = requests.subList(1, requests.size());
            if (playNext) {
                addAllFirst(rest);
            } else {
                queue.addAll(rest);
            }
            startTrack(first);
        } else if (playNext) {
            addAllFirst(requests);
        } else {
            queue.addAll(requests);
        }

        return new BatchEnqueueStats(
                batch,
                accepted.getFirst(),
                startedImmediately,
                accepted.size(),
                totalDurationMs,
                skippedUnavailable,
                skippedTooLong,
                skippedDuplicate,
                skippedQueueLimit
        );
    }

    public synchronized TrackRequest skipCurrent() {
        if (current == null) {
            throw new UserFacingException(messages.get("music.error.nothing_playing"));
        }
        TrackRequest skipped = current;
        skipVotes.clear();
        // Force advance even when LoopMode.TRACK is enabled? Standard skip advances to next track
        TrackRequest next = queue.pollFirst();
        if (loopMode == LoopMode.QUEUE) {
            queue.addLast(skipped.withTrack(skipped.track().makeClone()));
        }
        if (next != null) {
            startTrack(next);
        } else {
            current = null;
            player.stopTrack();
            listener.onQueueIdle();
        }
        return skipped;
    }

    public synchronized SkipVoteResult voteSkip(long userId, Set<Long> nonBotVoiceMembers) {
        if (current == null) {
            throw new UserFacingException(messages.get("music.error.nothing_playing"));
        }
        skipVotes.retainAll(nonBotVoiceMembers);
        skipVotes.add(userId);
        int listenerCount = Math.max(1, nonBotVoiceMembers.size());
        int required = Math.max(1, (int) Math.ceil(listenerCount * config.voteSkipRatio()));
        String title = current.track().getInfo().title;
        if (skipVotes.size() >= required) {
            skipCurrent();
            return new SkipVoteResult(true, skipVotes.size(), required, title);
        }
        return new SkipVoteResult(false, skipVotes.size(), required, title);
    }

    public synchronized void onMemberLeftVoice(long userId) {
        skipVotes.remove(userId);
    }

    public synchronized RemoveResult removeAt(int oneBasedPos, boolean wholePlaylist, long requesterId, boolean isDj) {
        if (queue.isEmpty()) {
            throw new UserFacingException(messages.get("music.error.queue_empty"));
        }
        if (oneBasedPos < 1 || oneBasedPos > queue.size()) {
            throw new UserFacingException(messages.get("music.error.invalid_position", queue.size()));
        }
        TrackRequest target = queue.get(oneBasedPos - 1);
        if (!isDj && target.requesterId() != requesterId) {
            throw new UserFacingException(messages.get("music.error.remove_not_owner"));
        }
        if (wholePlaylist && target.batch().isPresent()) {
            String batchId = target.batch().get().batchId();
            String plName = target.batch().get().playlistName();
            int removed = 0;
            Iterator<TrackRequest> it = queue.iterator();
            while (it.hasNext()) {
                TrackRequest req = it.next();
                if (req.batch().isPresent() && req.batch().get().batchId().equals(batchId)) {
                    it.remove();
                    removed++;
                }
            }
            return new RemoveResult(removed, Optional.of(plName), true);
        }

        queue.remove(oneBasedPos - 1);
        return new RemoveResult(1, Optional.of(target.track().getInfo().title), false);
    }

    public synchronized TrackRequest move(int fromOneBased, int toOneBased) {
        if (queue.isEmpty()) {
            throw new UserFacingException(messages.get("music.error.queue_empty"));
        }
        if (fromOneBased < 1 || fromOneBased > queue.size() || toOneBased < 1 || toOneBased > queue.size()) {
            throw new UserFacingException(messages.get("music.error.invalid_position", queue.size()));
        }
        TrackRequest item = queue.remove(fromOneBased - 1);
        queue.add(toOneBased - 1, item);
        return item;
    }

    public synchronized int shuffle() {
        if (queue.isEmpty()) {
            throw new UserFacingException(messages.get("music.error.queue_empty"));
        }
        Collections.shuffle(queue);
        return queue.size();
    }

    public synchronized void setLoopMode(LoopMode mode) {
        this.loopMode = mode;
    }

    public synchronized LoopMode getLoopMode() {
        return loopMode;
    }

    public synchronized void clear() {
        queue.clear();
        skipVotes.clear();
        current = null;
        loopMode = LoopMode.OFF;
        consecutiveFailures = 0;
        player.stopTrack();
    }

    public synchronized QueueSnapshot snapshot() {
        return new QueueSnapshot(
                Optional.ofNullable(current),
                List.copyOf(queue),
                loopMode,
                player.getVolume(),
                player.isPaused()
        );
    }

    public synchronized int playlistIndexOf(TrackRequest req) {
        if (req.batch().isEmpty()) {
            return -1;
        }
        // Compute 1-based position within the batch's total tracks
        String batchId = req.batch().get().batchId();
        int remaining = (int) queue.stream()
                .filter(r -> r.batch().isPresent() && r.batch().get().batchId().equals(batchId))
                .count();
        int total = req.batch().get().totalTracks();
        return Math.max(1, total - remaining);
    }

    @Override
    public void onTrackStart(AudioPlayer p, AudioTrack track) {
        TrackRequest cur;
        synchronized (this) {
            cur = this.current;
        }
        if (cur != null) {
            listener.onTrackStarted(cur);
        }
    }

    @Override
    public void onTrackEnd(AudioPlayer p, AudioTrack track, AudioTrackEndReason endReason) {
        if (!endReason.mayStartNext) {
            return;
        }
        TrackRequest nextToStart = null;
        boolean becameIdle = false;
        synchronized (this) {
            if (endReason == AudioTrackEndReason.FINISHED) {
                consecutiveFailures = 0;
                healthMonitor.recordSuccess();
            }
            skipVotes.clear();
            if (loopMode == LoopMode.TRACK && current != null) {
                nextToStart = current.withTrack(track.makeClone());
                current = nextToStart;
            } else {
                if (loopMode == LoopMode.QUEUE && current != null) {
                    queue.addLast(current.withTrack(track.makeClone()));
                }
                nextToStart = queue.pollFirst();
                current = nextToStart;
                if (nextToStart == null) {
                    becameIdle = true;
                }
            }
        }

        if (nextToStart != null) {
            player.playTrack(nextToStart.track());
        } else if (becameIdle) {
            listener.onQueueIdle();
        }
    }

    @Override
    public void onTrackException(AudioPlayer p, AudioTrack track, FriendlyException exception) {
        healthMonitor.recordFailure(exception);
        boolean stopAll;
        synchronized (this) {
            consecutiveFailures++;
            stopAll = consecutiveFailures >= 3;
            if (stopAll) {
                queue.clear();
                current = null;
            }
        }
        listener.onTrackError(track, exception, stopAll);
        if (stopAll) {
            player.stopTrack();
            listener.onQueueIdle();
        }
    }

    private void startTrack(TrackRequest req) {
        this.current = req;
        this.skipVotes.clear();
        player.playTrack(req.track());
    }

    private void validateTrackDuration(AudioTrack track) {
        if (track.getInfo().isStream) {
            if (!config.allowLivestream()) {
                throw new UserFacingException("Livestream hiện không được phép phát.");
            }
            return;
        }
        if (track.getDuration() > config.maxTrackDuration().toMillis()) {
            throw new UserFacingException(
                    messages.get("music.error.track_too_long", TimeFormat.formatHuman(config.maxTrackDuration())));
        }
    }

    private boolean isDuplicateInNext10(String identifier) {
        if (identifier == null) {
            return false;
        }
        if (current != null && identifier.equals(current.track().getIdentifier())) {
            return true;
        }
        int checked = 0;
        for (TrackRequest r : queue) {
            if (checked >= 10) {
                break;
            }
            if (identifier.equals(r.track().getIdentifier())) {
                return true;
            }
            checked++;
        }
        return false;
    }

    private long countActiveUserPlaylists(long requesterId) {
        Set<String> batchIds = new HashSet<>();
        if (current != null && current.requesterId() == requesterId && current.batch().isPresent()) {
            batchIds.add(current.batch().get().batchId());
        }
        for (TrackRequest req : queue) {
            if (req.requesterId() == requesterId && req.batch().isPresent()) {
                batchIds.add(req.batch().get().batchId());
            }
        }
        return batchIds.size();
    }

    private void addAllFirst(List<TrackRequest> items) {
        for (int i = items.size() - 1; i >= 0; i--) {
            queue.addFirst(items.get(i));
        }
    }
}
