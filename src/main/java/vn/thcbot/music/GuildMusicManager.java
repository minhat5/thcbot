package vn.thcbot.music;

import com.sedmelluq.discord.lavaplayer.player.AudioPlayer;
import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import vn.thcbot.common.Messages;
import vn.thcbot.config.MusicConfig;
import vn.thcbot.music.source.SourceHealthMonitor;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Per-guild holder for Lavaplayer {@link AudioPlayer}, {@link TrackScheduler},
 * JDA {@link LavaplayerAudioSendHandler}, and inactivity/empty-channel timers.
 */
public final class GuildMusicManager {
    private final long guildId;
    private final AudioPlayer player;
    private final TrackScheduler scheduler;
    private final LavaplayerAudioSendHandler sendHandler;

    private volatile long textChannelId;
    private final AtomicLong lastNowPlayingMessageId = new AtomicLong(0L);
    private volatile ScheduledFuture<?> idleTimeoutFuture;
    private volatile ScheduledFuture<?> emptyTimeoutFuture;
    private volatile ScheduledFuture<?> pausedTimeoutFuture;

    public GuildMusicManager(
            long guildId,
            AudioPlayerManager playerManager,
            MusicConfig config,
            Messages messages,
            SourceHealthMonitor healthMonitor,
            int initialVolume,
            TrackScheduler.Listener listener
    ) {
        this.guildId = guildId;
        this.player = playerManager.createPlayer();
        this.player.setVolume(initialVolume);
        this.scheduler = new TrackScheduler(this.player, config, messages, healthMonitor, listener);
        this.player.addListener(this.scheduler);
        this.sendHandler = new LavaplayerAudioSendHandler(this.player);
    }

    public long guildId() {
        return guildId;
    }

    public AudioPlayer player() {
        return player;
    }

    public TrackScheduler scheduler() {
        return scheduler;
    }

    public LavaplayerAudioSendHandler sendHandler() {
        return sendHandler;
    }

    public long textChannelId() {
        return textChannelId;
    }

    public void setTextChannelId(long textChannelId) {
        this.textChannelId = textChannelId;
    }

    public long getAndSetNowPlayingMessageId(long newMessageId) {
        return lastNowPlayingMessageId.getAndSet(newMessageId);
    }

    public synchronized void setIdleTimeout(ScheduledFuture<?> future) {
        cancelIdleTimeout();
        this.idleTimeoutFuture = future;
    }

    public synchronized void cancelIdleTimeout() {
        if (idleTimeoutFuture != null) {
            idleTimeoutFuture.cancel(false);
            idleTimeoutFuture = null;
        }
    }

    public synchronized void setEmptyTimeout(ScheduledFuture<?> future) {
        cancelEmptyTimeout();
        this.emptyTimeoutFuture = future;
    }

    public synchronized void cancelEmptyTimeout() {
        if (emptyTimeoutFuture != null) {
            emptyTimeoutFuture.cancel(false);
            emptyTimeoutFuture = null;
        }
    }

    public synchronized void setPausedTimeout(ScheduledFuture<?> future) {
        cancelPausedTimeout();
        this.pausedTimeoutFuture = future;
    }

    public synchronized void cancelPausedTimeout() {
        if (pausedTimeoutFuture != null) {
            pausedTimeoutFuture.cancel(false);
            pausedTimeoutFuture = null;
        }
    }

    public synchronized void cancelAllTimers() {
        cancelIdleTimeout();
        cancelEmptyTimeout();
        cancelPausedTimeout();
    }

    public void destroy() {
        cancelAllTimers();
        scheduler.clear();
        player.destroy();
    }
}
