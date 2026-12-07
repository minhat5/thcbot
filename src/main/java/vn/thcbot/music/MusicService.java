package vn.thcbot.music;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.tools.FriendlyException;
import com.sedmelluq.discord.lavaplayer.track.AudioTrack;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackInfo;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.GuildVoiceState;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.middleman.AudioChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.managers.AudioManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.thcbot.common.EmbedFactory;
import vn.thcbot.common.Messages;
import vn.thcbot.common.RateLimiter;
import vn.thcbot.common.TimeFormat;
import vn.thcbot.common.UserFacingException;
import vn.thcbot.config.GuildSettings;
import vn.thcbot.config.MusicConfig;
import vn.thcbot.music.model.LoopMode;
import vn.thcbot.music.model.PlayResult;
import vn.thcbot.music.model.PlaylistOffer;
import vn.thcbot.music.model.QueryClassifier.ClassifiedQuery;
import vn.thcbot.music.model.QueueSnapshot;
import vn.thcbot.music.model.TrackRequest;
import vn.thcbot.music.source.SearchCache;
import vn.thcbot.music.source.SourceHealthMonitor;
import vn.thcbot.music.source.TrackLoader;
import vn.thcbot.persistence.GuildSettingsRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Business facade for all Discord music playback, queue management, voice state handling, and playlist offers.
 */
public final class MusicService implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(MusicService.class);

    private final AudioPlayerManager playerManager;
    private final TrackLoader trackLoader;
    private final SearchCache searchCache;
    private final SourceHealthMonitor healthMonitor;
    private final GuildSettingsRepository settingsRepo;
    private final MusicConfig config;
    private final Messages messages;

    private final ConcurrentHashMap<Long, GuildMusicManager> managers = new ConcurrentHashMap<>();
    private final Cache<String, PlaylistOffer> playlistOffers;
    private final Cache<String, List<AudioTrack>> searchSessions;
    private final RateLimiter playlistCooldownLimiter;
    private final ScheduledExecutorService timerExecutor;

    private volatile JDA jda;

    public MusicService(
            AudioPlayerManager playerManager,
            TrackLoader trackLoader,
            SearchCache searchCache,
            SourceHealthMonitor healthMonitor,
            GuildSettingsRepository settingsRepo,
            MusicConfig config,
            Messages messages
    ) {
        this.playerManager = playerManager;
        this.trackLoader = trackLoader;
        this.searchCache = searchCache;
        this.healthMonitor = healthMonitor;
        this.settingsRepo = settingsRepo;
        this.config = config;
        this.messages = messages;

        this.playlistOffers = Caffeine.newBuilder()
                .expireAfterWrite(config.addPlaylistButtonTimeout().toMillis(), TimeUnit.MILLISECONDS)
                .maximumSize(5_000)
                .build();
        this.searchSessions = Caffeine.newBuilder()
                .expireAfterWrite(60, TimeUnit.SECONDS)
                .maximumSize(5_000)
                .build();

        double plPerSec = 1.0 / Math.max(1, config.playlistCooldown().toSeconds());
        this.playlistCooldownLimiter = new RateLimiter(plPerSec, 1.0);
        this.timerExecutor = Executors.newScheduledThreadPool(2, r -> {
            Thread t = new Thread(r, "music-timer");
            t.setDaemon(true);
            return t;
        });
    }

    public void attachJda(JDA jda) {
        this.jda = jda;
    }

    public CompletableFuture<PlayResult> play(
            Guild guild,
            Member member,
            GuildMessageChannel textChannel,
            String query,
            boolean shuffle,
            boolean playNext
    ) {
        GuildSettings settings = settingsRepo.get(guild.getIdLong());
        checkTextChannelAllowed(textChannel, settings);
        AudioChannel voiceChannel = requireVoicePreconditions(guild, member);
        if (playNext) {
            requireDj(member, voiceChannel, settings);
        }

        // Check playlist cooldown up front if query looks like a playlist URL
        ClassifiedQuery pre = vn.thcbot.music.model.QueryClassifier.classify(query, config);
        if (pre instanceof ClassifiedQuery.PlaylistUrl) {
            if (!playlistCooldownLimiter.tryAcquire(member.getIdLong())) {
                long wait = playlistCooldownLimiter.remainingSeconds(member.getIdLong());
                throw new UserFacingException(messages.get("music.error.playlist_cooldown", wait));
            }
        }

        GuildMusicManager manager = getOrCreateManager(guild, settings);
        manager.setTextChannelId(textChannel.getIdLong());
        connectVoiceIfNeeded(guild, voiceChannel, manager);

        return trackLoader.load(query).thenApply(loaded -> {
            manager.cancelIdleTimeout();
            if (loaded.playlist()) {
                String plName = loaded.playlistName().orElse("Playlist");
                String srcUrl = pre instanceof ClassifiedQuery.PlaylistUrl p ? p.playlistUrl() : query;
                TrackScheduler.BatchEnqueueStats stats = manager.scheduler().enqueuePlaylistBatch(
                        loaded.tracks(),
                        member.getIdLong(),
                        plName,
                        srcUrl,
                        shuffle,
                        playNext,
                        Optional.empty()
                );
                return new PlayResult.PlaylistAdded(
                        stats.batch(),
                        stats.firstTrack(),
                        stats.startedImmediately(),
                        stats.addedCount(),
                        stats.totalDurationMs(),
                        stats.skippedUnavailable(),
                        stats.skippedTooLong(),
                        stats.skippedDuplicate(),
                        stats.skippedQueueLimit()
                );
            }

            AudioTrack track = loaded.tracks().getFirst();
            TrackScheduler.EnqueueSingleResult res = manager.scheduler()
                    .enqueueSingle(track, member.getIdLong(), playNext);

            if (loaded.classified() instanceof ClassifiedQuery.VideoInPlaylist vp) {
                PlaylistOffer offer = new PlaylistOffer(
                        UUID.randomUUID().toString(),
                        guild.getIdLong(),
                        member.getIdLong(),
                        vp.playlistUrl(),
                        vp.playlistId(),
                        vp.videoId(),
                        Instant.now().plus(config.addPlaylistButtonTimeout())
                );
                playlistOffers.put(offer.offerId(), offer);
                return new PlayResult.VideoWithPlaylistOffer(
                        track, res.startedImmediately(), res.queuePosition(), offer);
            }

            Optional<String> notice = Optional.empty();
            if (loaded.classified() instanceof ClassifiedQuery.MixVideoOnly) {
                notice = Optional.of(messages.get("music.info.mix_ignored"));
            } else if (loaded.usedFallback()) {
                notice = Optional.of(messages.get("music.info.fallback_source"));
            }

            return new PlayResult.TrackAdded(
                    track, res.startedImmediately(), res.queuePosition(), loaded.usedFallback(), notice);
        });
    }

    public CompletableFuture<PlayResult.PlaylistAdded> acceptPlaylistOffer(Guild guild, Member member, String offerId) {
        PlaylistOffer offer = playlistOffers.getIfPresent(offerId);
        if (offer == null || offer.isExpired(Instant.now()) || offer.guildId() != guild.getIdLong()) {
            throw new UserFacingException(messages.get("music.error.offer_expired"));
        }
        if (offer.userId() != member.getIdLong()) {
            throw new UserFacingException(messages.get("music.error.button_not_owner"));
        }
        if (!playlistCooldownLimiter.tryAcquire(member.getIdLong())) {
            long wait = playlistCooldownLimiter.remainingSeconds(member.getIdLong());
            throw new UserFacingException(messages.get("music.error.playlist_cooldown", wait));
        }
        playlistOffers.invalidate(offerId);

        GuildSettings settings = settingsRepo.get(guild.getIdLong());
        AudioChannel voice = requireVoicePreconditions(guild, member);
        GuildMusicManager manager = getOrCreateManager(guild, settings);
        connectVoiceIfNeeded(guild, voice, manager);

        return trackLoader.loadPlaylistByUrl(offer.playlistUrl(), offer.playlistId()).thenApply(loaded -> {
            manager.cancelIdleTimeout();
            String plName = loaded.playlistName().orElse("Playlist");
            TrackScheduler.BatchEnqueueStats stats = manager.scheduler().enqueuePlaylistBatch(
                    loaded.tracks(),
                    member.getIdLong(),
                    plName,
                    offer.playlistUrl(),
                    false,
                    false,
                    Optional.of(offer.alreadyAddedVideoId())
            );
            return new PlayResult.PlaylistAdded(
                    stats.batch(),
                    stats.firstTrack(),
                    stats.startedImmediately(),
                    stats.addedCount(),
                    stats.totalDurationMs(),
                    stats.skippedUnavailable(),
                    stats.skippedTooLong(),
                    stats.skippedDuplicate(),
                    stats.skippedQueueLimit()
            );
        });
    }

    public CompletableFuture<List<AudioTrack>> searchTop5(
            Guild guild,
            Member member,
            GuildMessageChannel textChannel,
            String query,
            String sessionId
    ) {
        GuildSettings settings = settingsRepo.get(guild.getIdLong());
        checkTextChannelAllowed(textChannel, settings);
        requireVoicePreconditions(guild, member);
        return trackLoader.searchTop5(query).thenApply(tracks -> {
            searchSessions.put(sessionId, tracks);
            return tracks;
        });
    }

    public PlayResult.TrackAdded pickSearchResult(
            Guild guild,
            Member member,
            GuildMessageChannel textChannel,
            String sessionId,
            int index
    ) {
        List<AudioTrack> tracks = searchSessions.getIfPresent(sessionId);
        if (tracks == null || index < 0 || index >= tracks.size()) {
            throw new UserFacingException(messages.get("music.error.offer_expired"));
        }
        searchSessions.invalidate(sessionId);

        GuildSettings settings = settingsRepo.get(guild.getIdLong());
        AudioChannel voice = requireVoicePreconditions(guild, member);
        GuildMusicManager manager = getOrCreateManager(guild, settings);
        manager.setTextChannelId(textChannel.getIdLong());
        connectVoiceIfNeeded(guild, voice, manager);
        manager.cancelIdleTimeout();

        AudioTrack track = tracks.get(index).makeClone();
        TrackScheduler.EnqueueSingleResult res = manager.scheduler().enqueueSingle(track, member.getIdLong(), false);
        return new PlayResult.TrackAdded(track, res.startedImmediately(), res.queuePosition(), false, Optional.empty());
    }

    public void pause(Guild guild, Member member, GuildMessageChannel textChannel) {
        GuildSettings settings = settingsRepo.get(guild.getIdLong());
        checkTextChannelAllowed(textChannel, settings);
        requireSameVoice(guild, member);
        GuildMusicManager manager = requireActiveManager(guild);
        if (manager.scheduler().snapshot().current().isEmpty()) {
            throw new UserFacingException(messages.get("music.error.nothing_playing"));
        }
        manager.player().setPaused(true);
        schedulePausedTimeout(guild, manager);
    }

    public void resume(Guild guild, Member member, GuildMessageChannel textChannel) {
        GuildSettings settings = settingsRepo.get(guild.getIdLong());
        checkTextChannelAllowed(textChannel, settings);
        requireSameVoice(guild, member);
        GuildMusicManager manager = requireActiveManager(guild);
        if (manager.scheduler().snapshot().current().isEmpty()) {
            throw new UserFacingException(messages.get("music.error.nothing_playing"));
        }
        manager.player().setPaused(false);
        manager.cancelPausedTimeout();
    }

    public TrackScheduler.SkipVoteResult skip(Guild guild, Member member, GuildMessageChannel textChannel) {
        GuildSettings settings = settingsRepo.get(guild.getIdLong());
        checkTextChannelAllowed(textChannel, settings);
        AudioChannel voice = requireSameVoice(guild, member);
        GuildMusicManager manager = requireActiveManager(guild);

        QueueSnapshot snap = manager.scheduler().snapshot();
        TrackRequest cur = snap.current()
                .orElseThrow(() -> new UserFacingException(messages.get("music.error.nothing_playing")));

        boolean isRequester = cur.requesterId() == member.getIdLong();
        boolean isDj = isDj(member, voice, settings);
        if (isRequester || isDj) {
            TrackRequest skipped = manager.scheduler().skipCurrent();
            return new TrackScheduler.SkipVoteResult(true, 1, 1, skipped.track().getInfo().title);
        }

        Set<Long> listeners = nonBotMembersIn(voice);
        return manager.scheduler().voteSkip(member.getIdLong(), listeners);
    }

    public void stop(Guild guild, Member member, GuildMessageChannel textChannel) {
        GuildSettings settings = settingsRepo.get(guild.getIdLong());
        checkTextChannelAllowed(textChannel, settings);
        AudioChannel voice = requireSameVoice(guild, member);
        requireDj(member, voice, settings);
        destroyGuildManager(guild);
    }

    public void leave(Guild guild, Member member, GuildMessageChannel textChannel) {
        stop(guild, member, textChannel);
    }

    public QueueSnapshot getQueue(Guild guild) {
        GuildMusicManager manager = managers.get(guild.getIdLong());
        if (manager == null) {
            return new QueueSnapshot(Optional.empty(), List.of(), LoopMode.OFF, config.defaultVolume(), false);
        }
        return manager.scheduler().snapshot();
    }

    public Optional<GuildMusicManager> getManager(long guildId) {
        return Optional.ofNullable(managers.get(guildId));
    }

    public TrackScheduler.RemoveResult remove(
            Guild guild,
            Member member,
            GuildMessageChannel textChannel,
            int position,
            boolean wholePlaylist
    ) {
        GuildSettings settings = settingsRepo.get(guild.getIdLong());
        checkTextChannelAllowed(textChannel, settings);
        AudioChannel voice = requireSameVoice(guild, member);
        GuildMusicManager manager = requireActiveManager(guild);
        boolean dj = isDj(member, voice, settings);
        return manager.scheduler().removeAt(position, wholePlaylist, member.getIdLong(), dj);
    }

    public TrackRequest move(Guild guild, Member member, GuildMessageChannel textChannel, int from, int to) {
        GuildSettings settings = settingsRepo.get(guild.getIdLong());
        checkTextChannelAllowed(textChannel, settings);
        AudioChannel voice = requireSameVoice(guild, member);
        requireDj(member, voice, settings);
        return requireActiveManager(guild).scheduler().move(from, to);
    }

    public int shuffle(Guild guild, Member member, GuildMessageChannel textChannel) {
        GuildSettings settings = settingsRepo.get(guild.getIdLong());
        checkTextChannelAllowed(textChannel, settings);
        AudioChannel voice = requireSameVoice(guild, member);
        requireDj(member, voice, settings);
        return requireActiveManager(guild).scheduler().shuffle();
    }

    public void setLoop(Guild guild, Member member, GuildMessageChannel textChannel, LoopMode mode) {
        GuildSettings settings = settingsRepo.get(guild.getIdLong());
        checkTextChannelAllowed(textChannel, settings);
        AudioChannel voice = requireSameVoice(guild, member);
        requireDj(member, voice, settings);
        requireActiveManager(guild).scheduler().setLoopMode(mode);
    }

    public void setVolume(Guild guild, Member member, GuildMessageChannel textChannel, int volume) {
        if (volume < 0 || volume > 150) {
            throw new UserFacingException("Âm lượng phải nằm trong khoảng 0 - 150.");
        }
        GuildSettings settings = settingsRepo.get(guild.getIdLong());
        checkTextChannelAllowed(textChannel, settings);
        AudioChannel voice = requireSameVoice(guild, member);
        requireDj(member, voice, settings);
        requireActiveManager(guild).player().setVolume(volume);
    }

    public long seek(Guild guild, Member member, GuildMessageChannel textChannel, String timestamp) {
        GuildSettings settings = settingsRepo.get(guild.getIdLong());
        checkTextChannelAllowed(textChannel, settings);
        AudioChannel voice = requireSameVoice(guild, member);
        requireDj(member, voice, settings);
        GuildMusicManager manager = requireActiveManager(guild);
        TrackRequest cur = manager.scheduler().snapshot().current()
                .orElseThrow(() -> new UserFacingException(messages.get("music.error.nothing_playing")));
        if (cur.track().getInfo().isStream || !cur.track().isSeekable()) {
            throw new UserFacingException(messages.get("music.error.cannot_seek_live"));
        }
        long posMs = TimeFormat.parseTimestampMillis(timestamp)
                .orElseThrow(() -> new UserFacingException(messages.get("music.error.invalid_timestamp")));
        if (posMs > cur.track().getDuration()) {
            throw new UserFacingException(
                    messages.get("music.error.seek_out_of_range", TimeFormat.formatDuration(cur.track().getDuration())));
        }
        cur.track().setPosition(posMs);
        return posMs;
    }

    public void handleVoiceStateUpdate(Guild guild, Member member, AudioChannel left, AudioChannel joined) {
        if (member.getIdLong() == guild.getSelfMember().getIdLong()) {
            // Bot disconnected or kicked from voice channel
            if (joined == null && left != null) {
                destroyGuildManager(guild);
            }
            return;
        }

        GuildMusicManager manager = managers.get(guild.getIdLong());
        if (manager == null) {
            return;
        }
        AudioChannel botChannel = guild.getAudioManager().getConnectedChannel();
        if (botChannel == null) {
            return;
        }

        if (left != null && left.getIdLong() == botChannel.getIdLong()) {
            manager.scheduler().onMemberLeftVoice(member.getIdLong());
        }

        Set<Long> nonBotListeners = nonBotMembersIn(botChannel);
        if (nonBotListeners.isEmpty()) {
            if (!manager.player().isPaused()) {
                manager.player().setPaused(true);
                sendTextNotice(guild, manager, messages.get("music.info.empty_paused"));
            }
            scheduleEmptyTimeout(guild, manager);
        } else {
            manager.cancelEmptyTimeout();
            if (manager.player().isPaused() && manager.scheduler().snapshot().current().isPresent()) {
                // Keep manual /pause paused; only auto-resume if pausedTimeout wasn't manually triggered?
                // To stay predictable, cancel empty timer; user can /resume if manually paused.
            }
        }
    }

    public int activePlayerCount() {
        return (int) managers.values().stream()
                .filter(m -> m.player().getPlayingTrack() != null)
                .count();
    }

    public SourceHealthMonitor.HealthSnapshot youtubeHealth() {
        return healthMonitor.snapshot();
    }

    public SearchCache searchCache() {
        return searchCache;
    }

    public MessageEmbed buildNowPlayingEmbed(GuildMusicManager manager, TrackRequest req) {
        AudioTrack track = req.track();
        AudioTrackInfo info = track.getInfo();
        EmbedBuilder eb = EmbedFactory.builder(EmbedFactory.INFO)
                .setTitle("🎶 " + messages.get("music.info.track_started"))
                .setDescription("**[" + info.title + "](" + info.uri + ")**\n"
                        + "Tác giả: **" + info.author + "**\n"
                        + TimeFormat.progressBar(track.getPosition(), info.length, 14)
                        + " `" + TimeFormat.formatDuration(track.getPosition())
                        + " / " + TimeFormat.formatDuration(info.length) + "`")
                .addField("Người yêu cầu", "<@" + req.requesterId() + ">", true)
                .addField("Còn trong hàng đợi", manager.scheduler().snapshot().upcoming().size() + " bài", true);

        if (req.batch().isPresent()) {
            var batch = req.batch().get();
            int idx = manager.scheduler().playlistIndexOf(req);
            eb.addField("Playlist", "Bài " + idx + "/" + batch.totalTracks() + " trong *" + batch.playlistName() + "*", false);
        }
        if (info.artworkUrl != null && !info.artworkUrl.isBlank()) {
            eb.setThumbnail(info.artworkUrl);
        }
        return eb.build();
    }

    private GuildMusicManager getOrCreateManager(Guild guild, GuildSettings settings) {
        return managers.computeIfAbsent(guild.getIdLong(), id -> {
            TrackScheduler.Listener listener = new TrackScheduler.Listener() {
                @Override
                public void onTrackStarted(TrackRequest request) {
                    timerExecutor.execute(() -> handleTrackStartedAsync(guild.getIdLong(), request));
                }

                @Override
                public void onQueueIdle() {
                    timerExecutor.execute(() -> handleQueueIdleAsync(guild.getIdLong()));
                }

                @Override
                public void onTrackError(AudioTrack track, FriendlyException exception, boolean stopped) {
                    timerExecutor.execute(() -> handleTrackErrorAsync(guild.getIdLong(), track, exception, stopped));
                }
            };
            return new GuildMusicManager(
                    id,
                    playerManager,
                    config,
                    messages,
                    healthMonitor,
                    settings.effectiveVolume(config),
                    listener
            );
        });
    }

    private void handleTrackStartedAsync(long guildId, TrackRequest request) {
        GuildMusicManager manager = managers.get(guildId);
        if (manager == null || jda == null) {
            return;
        }
        manager.cancelIdleTimeout();
        Guild guild = jda.getGuildById(guildId);
        if (guild == null) {
            return;
        }
        TextChannel tc = guild.getTextChannelById(manager.textChannelId());
        if (tc == null || !tc.canTalk()) {
            return;
        }
        long previousMsgId = manager.getAndSetNowPlayingMessageId(0L);
        if (previousMsgId != 0L) {
            tc.deleteMessageById(previousMsgId).queue(null, err -> {});
        }
        tc.sendMessageEmbeds(buildNowPlayingEmbed(manager, request))
                .queue(msg -> manager.getAndSetNowPlayingMessageId(msg.getIdLong()),
                        err -> log.debug("Không gửi được Now Playing: {}", err.getMessage()));
    }

    private void handleQueueIdleAsync(long guildId) {
        GuildMusicManager manager = managers.get(guildId);
        if (manager == null) {
            return;
        }
        Duration idle = config.idleTimeout();
        manager.setIdleTimeout(timerExecutor.schedule(() -> {
            GuildMusicManager currentMgr = managers.get(guildId);
            if (currentMgr != null && currentMgr.scheduler().snapshot().current().isEmpty()) {
                Guild guild = jda != null ? jda.getGuildById(guildId) : null;
                if (guild != null) {
                    sendTextNotice(guild, currentMgr, messages.get("music.info.idle_left", TimeFormat.formatHuman(idle)));
                    destroyGuildManager(guild);
                }
            }
        }, idle.toMillis(), TimeUnit.MILLISECONDS));
    }

    private void handleTrackErrorAsync(long guildId, AudioTrack track, FriendlyException ex, boolean stopped) {
        log.warn("Lỗi phát bài '{}' trong guild {}: {}", track.getInfo().title, guildId, ex.getMessage());
        GuildMusicManager manager = managers.get(guildId);
        if (manager == null || jda == null) {
            return;
        }
        Guild guild = jda.getGuildById(guildId);
        if (guild == null) {
            return;
        }
        String text = stopped
                ? messages.get("music.error.consecutive_failures", 3)
                : messages.get("music.error.track_exception", track.getInfo().title);
        sendTextNotice(guild, manager, text);
    }

    private void scheduleEmptyTimeout(Guild guild, GuildMusicManager manager) {
        Duration timeout = config.emptyChannelTimeout();
        manager.setEmptyTimeout(timerExecutor.schedule(() -> {
            AudioChannel ch = guild.getAudioManager().getConnectedChannel();
            if (ch == null || nonBotMembersIn(ch).isEmpty()) {
                sendTextNotice(guild, manager, messages.get("music.info.empty_left"));
                destroyGuildManager(guild);
            }
        }, timeout.toMillis(), TimeUnit.MILLISECONDS));
    }

    private void schedulePausedTimeout(Guild guild, GuildMusicManager manager) {
        Duration timeout = config.pausedTimeout();
        manager.setPausedTimeout(timerExecutor.schedule(() -> {
            if (manager.player().isPaused()) {
                destroyGuildManager(guild);
            }
        }, timeout.toMillis(), TimeUnit.MILLISECONDS));
    }

    private void sendTextNotice(Guild guild, GuildMusicManager manager, String text) {
        TextChannel tc = guild.getTextChannelById(manager.textChannelId());
        if (tc != null && tc.canTalk()) {
            tc.sendMessageEmbeds(EmbedFactory.info("Nhạc", text)).queue(null, err -> {});
        }
    }

    private void destroyGuildManager(Guild guild) {
        GuildMusicManager removed = managers.remove(guild.getIdLong());
        if (removed != null) {
            removed.destroy();
        }
        AudioManager am = guild.getAudioManager();
        am.setSendingHandler(null);
        if (am.isConnected()) {
            am.closeAudioConnection();
        }
    }

    private void connectVoiceIfNeeded(Guild guild, AudioChannel target, GuildMusicManager manager) {
        AudioManager am = guild.getAudioManager();
        am.setSendingHandler(manager.sendHandler());
        am.setSelfDeafened(true);
        if (!am.isConnected() || am.getConnectedChannel() == null
                || am.getConnectedChannel().getIdLong() != target.getIdLong()) {
            am.openAudioConnection(target);
        }
    }

    private void checkTextChannelAllowed(GuildMessageChannel channel, GuildSettings settings) {
        if (settings.musicChannelId().isPresent()
                && settings.musicChannelId().getAsLong() != channel.getIdLong()) {
            throw new UserFacingException(
                    messages.get("music.error.wrong_text_channel", "<#" + settings.musicChannelId().getAsLong() + ">"));
        }
    }

    private AudioChannel requireVoicePreconditions(Guild guild, Member member) {
        GuildVoiceState userState = member.getVoiceState();
        if (userState == null || !userState.inAudioChannel() || userState.getChannel() == null) {
            throw new UserFacingException(messages.get("music.error.not_in_voice"));
        }
        AudioChannel userChannel = userState.getChannel();
        AudioChannel botChannel = guild.getAudioManager().getConnectedChannel();
        if (botChannel != null && botChannel.getIdLong() != userChannel.getIdLong()) {
            throw new UserFacingException(messages.get("music.error.different_voice", botChannel.getName()));
        }

        Member self = guild.getSelfMember();
        if (!self.hasPermission(userChannel, Permission.VOICE_CONNECT, Permission.VOICE_SPEAK)) {
            throw new UserFacingException(messages.get("music.error.missing_voice_perm", userChannel.getName()));
        }
        if (botChannel == null && userChannel instanceof net.dv8tion.jda.api.entities.channel.concrete.VoiceChannel vc) {
            int limit = vc.getUserLimit();
            if (limit > 0 && vc.getMembers().size() >= limit
                    && !self.hasPermission(userChannel, Permission.VOICE_MOVE_OTHERS)) {
                throw new UserFacingException(messages.get("music.error.voice_full", userChannel.getName()));
            }
        }
        return userChannel;
    }

    private AudioChannel requireSameVoice(Guild guild, Member member) {
        GuildVoiceState userState = member.getVoiceState();
        if (userState == null || !userState.inAudioChannel() || userState.getChannel() == null) {
            throw new UserFacingException(messages.get("music.error.not_in_voice"));
        }
        AudioChannel userChannel = userState.getChannel();
        AudioChannel botChannel = guild.getAudioManager().getConnectedChannel();
        if (botChannel != null && botChannel.getIdLong() != userChannel.getIdLong()) {
            throw new UserFacingException(messages.get("music.error.different_voice", botChannel.getName()));
        }
        return userChannel;
    }

    private GuildMusicManager requireActiveManager(Guild guild) {
        GuildMusicManager mgr = managers.get(guild.getIdLong());
        if (mgr == null) {
            throw new UserFacingException(messages.get("music.error.nothing_playing"));
        }
        return mgr;
    }

    private void requireDj(Member member, AudioChannel voice, GuildSettings settings) {
        if (!isDj(member, voice, settings)) {
            throw new UserFacingException(messages.get("music.error.need_dj"));
        }
    }

    private boolean isDj(Member member, AudioChannel voice, GuildSettings settings) {
        if (member.hasPermission(Permission.MANAGE_CHANNEL) || member.hasPermission(Permission.ADMINISTRATOR)) {
            return true;
        }
        if (settings.djRoleId().isPresent()) {
            long djRole = settings.djRoleId().getAsLong();
            if (member.getRoles().stream().anyMatch(r -> r.getIdLong() == djRole)) {
                return true;
            }
        }
        Set<Long> listeners = nonBotMembersIn(voice);
        return listeners.size() == 1 && listeners.contains(member.getIdLong());
    }

    private static Set<Long> nonBotMembersIn(AudioChannel channel) {
        return channel.getMembers().stream()
                .filter(m -> !m.getUser().isBot())
                .map(Member::getIdLong)
                .collect(Collectors.toSet());
    }

    @Override
    public void close() {
        for (GuildMusicManager mgr : managers.values()) {
            mgr.destroy();
        }
        managers.clear();
        timerExecutor.shutdownNow();
        playerManager.shutdown();
    }
}
