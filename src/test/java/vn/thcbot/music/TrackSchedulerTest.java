package vn.thcbot.music;

import com.sedmelluq.discord.lavaplayer.player.AudioPlayer;
import com.sedmelluq.discord.lavaplayer.tools.FriendlyException;
import com.sedmelluq.discord.lavaplayer.track.AudioTrack;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackEndReason;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackInfo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.thcbot.common.Messages;
import vn.thcbot.common.UserFacingException;
import vn.thcbot.config.ConfigLoader;
import vn.thcbot.config.MusicConfig;
import vn.thcbot.music.model.LoopMode;
import vn.thcbot.music.source.SourceHealthMonitor;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TrackSchedulerTest {

    private MusicConfig config;
    private Messages messages;
    private AudioPlayer player;
    private SourceHealthMonitor healthMonitor;
    private TrackScheduler scheduler;
    private AtomicInteger startedCount;
    private AtomicBoolean idleCalled;
    private AtomicBoolean stoppedDueToErrors;

    @BeforeEach
    void setUp() {
        config = ConfigLoader.load(null, Path.of("config/application.yml"), Map.of("DISCORD_TOKEN", "dummy")).music();
        messages = new Messages();
        player = mock(AudioPlayer.class);
        healthMonitor = new SourceHealthMonitor(config.youtube().circuitBreaker(), m -> {});
        startedCount = new AtomicInteger();
        idleCalled = new AtomicBoolean();
        stoppedDueToErrors = new AtomicBoolean();
        scheduler = new TrackScheduler(player, config, messages, healthMonitor, new TrackScheduler.Listener() {
            @Override
            public void onTrackStarted(vn.thcbot.music.model.TrackRequest request) {
                startedCount.incrementAndGet();
            }

            @Override
            public void onQueueIdle() {
                idleCalled.set(true);
            }

            @Override
            public void onTrackError(AudioTrack track, FriendlyException exception, boolean stopped) {
                if (stopped) {
                    stoppedDueToErrors.set(true);
                }
            }
        });
    }

    @Test
    void enqueueSingleStartsFirstAndRejectsDuplicatesInNext10() {
        AudioTrack t1 = mockTrack("id1", "Track 1", 120_000, false);
        AudioTrack t2 = mockTrack("id2", "Track 2", 120_000, false);

        var r1 = scheduler.enqueueSingle(t1, 100L, false);
        assertThat(r1.startedImmediately()).isTrue();
        verify(player).playTrack(t1);

        var r2 = scheduler.enqueueSingle(t2, 100L, false);
        assertThat(r2.startedImmediately()).isFalse();
        assertThat(r2.queuePosition()).isEqualTo(1);

        AudioTrack dup = mockTrack("id2", "Track 2", 120_000, false);
        assertThatThrownBy(() -> scheduler.enqueueSingle(dup, 100L, false))
                .isInstanceOf(UserFacingException.class);
    }

    @Test
    void playlistBatchFiltersTooLongDuplicatesAndRemovesWholeBatch() {
        AudioTrack ok1 = mockTrack("p1", "Song 1", 180_000, false);
        AudioTrack ok2 = mockTrack("p2", "Song 2", 200_000, false);
        AudioTrack dup = mockTrack("p2", "Song 2 dup", 200_000, false);
        AudioTrack tooLong = mockTrack("p3", "10 Hours", 10 * 3600_000L, false);
        AudioTrack live = mockTrack("p4", "Live Stream", Long.MAX_VALUE, true);

        var stats = scheduler.enqueuePlaylistBatch(
                List.of(ok1, ok2, dup, tooLong, live),
                10L,
                "My Playlist",
                "https://www.youtube.com/playlist?list=PL1",
                false,
                false,
                Optional.empty()
        );
        assertThat(stats.startedImmediately()).isTrue();
        assertThat(stats.addedCount()).isEqualTo(3); // ok1 playing + ok2, live in queue
        assertThat(stats.skippedTooLong()).isEqualTo(1);
        assertThat(stats.skippedDuplicate()).isEqualTo(1);

        // Remove whole playlist in upcoming queue (leaves currently playing ok1 running)
        var removed = scheduler.removeAt(1, true, 10L, false);
        assertThat(removed.playlistScope()).isTrue();
        assertThat(removed.removedCount()).isEqualTo(2);
        assertThat(scheduler.snapshot().upcoming()).isEmpty();
    }

    @Test
    void loopModesAndVoteSkipBehaveAsSpecified() {
        AudioTrack t1 = mockTrack("a", "A", 100_000, false);
        AudioTrack t2 = mockTrack("b", "B", 100_000, false);
        scheduler.enqueueSingle(t1, 1L, false);
        scheduler.enqueueSingle(t2, 1L, false);

        scheduler.setLoopMode(LoopMode.TRACK);
        scheduler.onTrackEnd(player, t1, AudioTrackEndReason.FINISHED);
        // t1 clone replayed
        assertThat(scheduler.snapshot().upcoming()).hasSize(1);

        scheduler.setLoopMode(LoopMode.QUEUE);
        // 3 listeners -> need 2 votes (ceil(3 * 0.5))
        var v1 = scheduler.voteSkip(10L, Set.of(10L, 20L, 30L));
        assertThat(v1.skippedNow()).isFalse();
        assertThat(v1.requiredVotes()).isEqualTo(2);

        var v2 = scheduler.voteSkip(20L, Set.of(10L, 20L, 30L));
        assertThat(v2.skippedNow()).isTrue();
        verify(player, times(3)).playTrack(any());
    }

    @Test
    void threeConsecutiveFailuresStopQueue() {
        AudioTrack t1 = mockTrack("e1", "E1", 100_000, false);
        AudioTrack t2 = mockTrack("e2", "E2", 100_000, false);
        scheduler.enqueueSingle(t1, 1L, false);
        scheduler.enqueueSingle(t2, 1L, false);

        FriendlyException ex = new FriendlyException("403", FriendlyException.Severity.SUSPICIOUS, null);
        scheduler.onTrackException(player, t1, ex);
        scheduler.onTrackException(player, t1, ex);
        assertThat(stoppedDueToErrors.get()).isFalse();
        scheduler.onTrackException(player, t1, ex);
        assertThat(stoppedDueToErrors.get()).isTrue();
        assertThat(idleCalled.get()).isTrue();
        assertThat(scheduler.snapshot().upcoming()).isEmpty();
    }

    private static AudioTrack mockTrack(String id, String title, long durationMs, boolean isStream) {
        AudioTrack track = mock(AudioTrack.class);
        AudioTrackInfo info = new AudioTrackInfo(title, "Author", durationMs, id, isStream, "https://youtu.be/" + id);
        when(track.getInfo()).thenReturn(info);
        when(track.getIdentifier()).thenReturn(id);
        when(track.getDuration()).thenReturn(durationMs);
        when(track.makeClone()).thenAnswer(inv -> mockTrack(id, title, durationMs, isStream));
        return track;
    }
}
