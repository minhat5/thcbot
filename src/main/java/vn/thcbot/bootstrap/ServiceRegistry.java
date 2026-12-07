package vn.thcbot.bootstrap;

import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import net.dv8tion.jda.api.JDA;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.thcbot.antiscam.AntiScamService;
import vn.thcbot.antiscam.action.ActionExecutor;
import vn.thcbot.antiscam.action.ModLogPublisher;
import vn.thcbot.antiscam.domain.DomainBlocklist;
import vn.thcbot.antiscam.rule.MessageFingerprintTracker;
import vn.thcbot.command.CommandRegistry;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.command.general.AdminCommand;
import vn.thcbot.command.general.HelpCommand;
import vn.thcbot.command.general.PingCommand;
import vn.thcbot.command.moderation.AntiScamCommand;
import vn.thcbot.command.moderation.MusicConfigCommand;
import vn.thcbot.command.music.LeaveCommand;
import vn.thcbot.command.music.LoopCommand;
import vn.thcbot.command.music.MoveCommand;
import vn.thcbot.command.music.NowPlayingCommand;
import vn.thcbot.command.music.PauseCommand;
import vn.thcbot.command.music.PlayCommand;
import vn.thcbot.command.music.QueueCommand;
import vn.thcbot.command.music.RemoveCommand;
import vn.thcbot.command.music.ResumeCommand;
import vn.thcbot.command.music.SearchCommand;
import vn.thcbot.command.music.SeekCommand;
import vn.thcbot.command.music.ShuffleCommand;
import vn.thcbot.command.music.SkipCommand;
import vn.thcbot.command.music.StopCommand;
import vn.thcbot.command.music.VolumeCommand;
import vn.thcbot.common.Messages;
import vn.thcbot.config.BotConfig;
import vn.thcbot.music.MusicService;
import vn.thcbot.music.source.AudioSourceFactory;
import vn.thcbot.music.source.PoTokenRefresher;
import vn.thcbot.music.source.SearchCache;
import vn.thcbot.music.source.SourceHealthMonitor;
import vn.thcbot.music.source.TrackLoader;
import vn.thcbot.persistence.Database;
import vn.thcbot.persistence.GuildSettingsRepository;
import vn.thcbot.persistence.ModerationLogRepository;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Manual dependency-injection container holding all singletons in startup/shutdown order.
 */
public final class ServiceRegistry implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(ServiceRegistry.class);

    private final BotConfig config;
    private final Messages messages;
    private final Database database;
    private final GuildSettingsRepository settingsRepo;
    private final ModerationLogRepository logRepo;
    private final SearchCache searchCache;
    private final SourceHealthMonitor healthMonitor;
    private final PoTokenRefresher poTokenRefresher;
    private final MusicService musicService;
    private final DomainBlocklist blocklist;
    private final ModLogPublisher modLogPublisher;
    private final AntiScamService antiScamService;
    private final CommandRegistry commandRegistry;
    private final AtomicReference<JDA> jdaRef = new AtomicReference<>();

    public ServiceRegistry(BotConfig config) {
        this.config = config;
        this.messages = new Messages();
        this.database = new Database(config.databasePath());
        this.settingsRepo = new GuildSettingsRepository(database);
        this.logRepo = new ModerationLogRepository(database);

        Consumer<String> ownerAlert = msg -> {
            JDA jda = jdaRef.get();
            if (jda != null && config.ownerId().isPresent()) {
                jda.retrieveUserById(config.ownerId().getAsLong()).queue(
                        user -> user.openPrivateChannel().queue(
                                pc -> pc.sendMessage(msg).queue(null, e -> {}),
                                e -> {}
                        ),
                        e -> log.warn("Không gửi được cảnh báo cho owner: {}", e.getMessage())
                );
            }
        };

        AudioSourceFactory sourceFactory = new AudioSourceFactory();
        AudioPlayerManager playerManager = sourceFactory.create(config);
        this.searchCache = new SearchCache(config.music());
        this.healthMonitor = new SourceHealthMonitor(config.music().youtube().circuitBreaker(), ownerAlert);
        this.poTokenRefresher = new PoTokenRefresher(
                config.youtubePoTokenProviderUrl(),
                config.music().youtube().poTokenRefreshInterval()
        );
        TrackLoader trackLoader = new TrackLoader(
                playerManager, searchCache, healthMonitor, config.music(), messages);
        this.musicService = new MusicService(
                playerManager, trackLoader, searchCache, healthMonitor, settingsRepo, config.music(), messages);

        this.blocklist = new DomainBlocklist(
                Path.of("config", "blocklist"),
                config.antiscam().blocklistSources(),
                config.antiscam().blocklistRefresh(),
                ownerAlert
        );
        MessageFingerprintTracker tracker = new MessageFingerprintTracker();
        this.modLogPublisher = new ModLogPublisher(settingsRepo, tracker, blocklist, messages);
        ActionExecutor actionExecutor = new ActionExecutor(config.antiscam(), modLogPublisher, logRepo, messages);
        this.antiScamService = new AntiScamService(
                config.antiscam(), settingsRepo, logRepo, blocklist, tracker, actionExecutor);

        List<SlashCommand> commands = List.of(
                new PlayCommand(musicService, config.music()),
                new SearchCommand(musicService, config.music()),
                new PauseCommand(musicService),
                new ResumeCommand(musicService),
                new SkipCommand(musicService),
                new StopCommand(musicService),
                new LeaveCommand(musicService),
                new QueueCommand(musicService),
                new NowPlayingCommand(musicService),
                new RemoveCommand(musicService),
                new MoveCommand(musicService),
                new ShuffleCommand(musicService),
                new LoopCommand(musicService),
                new VolumeCommand(musicService),
                new SeekCommand(musicService),
                new AntiScamCommand(config.antiscam(), settingsRepo, logRepo, antiScamService),
                new MusicConfigCommand(config.music(), settingsRepo),
                new PingCommand(),
                new HelpCommand(),
                new AdminCommand(config, musicService, poTokenRefresher, blocklist, logRepo)
        );
        this.commandRegistry = new CommandRegistry(commands, messages);
    }

    public void attachJda(JDA jda) {
        this.jdaRef.set(jda);
        this.musicService.attachJda(jda);
    }

    public BotConfig config() {
        return config;
    }

    public Messages messages() {
        return messages;
    }

    public MusicService musicService() {
        return musicService;
    }

    public ModLogPublisher modLogPublisher() {
        return modLogPublisher;
    }

    public AntiScamService antiScamService() {
        return antiScamService;
    }

    public CommandRegistry commandRegistry() {
        return commandRegistry;
    }

    @Override
    public void close() {
        safeClose("poTokenRefresher", poTokenRefresher);
        safeClose("musicService", musicService);
        safeClose("antiScamService", antiScamService);
        safeClose("blocklist", blocklist);
        safeClose("database", database);
    }

    private static void safeClose(String name, AutoCloseable closeable) {
        try {
            closeable.close();
        } catch (Exception e) {
            log.warn("Lỗi đóng {}: {}", name, e.getMessage());
        }
    }
}
