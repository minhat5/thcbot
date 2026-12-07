package vn.thcbot.bootstrap;

import moe.kyokobot.libdave.DaveFactory;
import moe.kyokobot.libdave.NativeDaveFactory;
import moe.kyokobot.libdave.jda.LDJDADaveSessionFactory;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.audio.AudioModuleConfig;
import net.dv8tion.jda.api.audio.dave.DaveSessionFactory;
import net.dv8tion.jda.api.entities.Activity;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.requests.GatewayIntent;
import net.dv8tion.jda.api.utils.MemberCachePolicy;
import net.dv8tion.jda.api.utils.cache.CacheFlag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.thcbot.config.BotConfig;
import vn.thcbot.config.ConfigLoader;
import vn.thcbot.listener.ButtonListener;
import vn.thcbot.listener.MessageListener;
import vn.thcbot.listener.SlashCommandListener;
import vn.thcbot.listener.VoiceStateListener;

import java.time.Duration;
import java.util.EnumSet;

/**
 * Application bootstrapper executing the 8-step startup lifecycle and graceful shutdown hook.
 */
public final class Bootstrap {
    private static final Logger log = LoggerFactory.getLogger(Bootstrap.class);

    private Bootstrap() {
    }

    public static void start() throws InterruptedException {
        // 1. Load config (fail-fast if DISCORD_TOKEN is missing)
        BotConfig config = ConfigLoader.load();
        System.setProperty("LOG_LEVEL", config.logLevel());

        log.info("Đang khởi động THCBot...");
        ServiceRegistry registry = new ServiceRegistry(config);

        // 2. Build JDA with DAVE E2EE audio support & minimal memory cache
        JDABuilder builder = JDABuilder.createDefault(
                        config.discordToken(),
                        EnumSet.of(
                                GatewayIntent.GUILD_MESSAGES,
                                GatewayIntent.MESSAGE_CONTENT,
                                GatewayIntent.GUILD_MEMBERS,
                                GatewayIntent.GUILD_VOICE_STATES
                        )
                )
                .enableCache(CacheFlag.VOICE_STATE)
                .disableCache(CacheFlag.ACTIVITY, CacheFlag.EMOJI, CacheFlag.STICKER, CacheFlag.SCHEDULED_EVENTS)
                .setMemberCachePolicy(MemberCachePolicy.VOICE.or(MemberCachePolicy.OWNER))
                .setActivity(Activity.listening("/play · /help"))
                .addEventListeners(
                        new SlashCommandListener(registry.commandRegistry()),
                        new ButtonListener(registry.musicService(), registry.modLogPublisher(), registry.messages()),
                        new MessageListener(registry.antiScamService()),
                        new VoiceStateListener(registry.musicService())
                );

        configureDaveAudio(builder);

        JDA jda = builder.build();
        jda.awaitReady();
        registry.attachJda(jda);

        // 3. Sync slash commands (guild-scoped for dev, global for prod)
        syncCommands(jda, config, registry);

        // 4. Register graceful shutdown hook
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            log.info("Đang dừng THCBot...");
            registry.close();
            jda.shutdown();
            try {
                if (!jda.awaitShutdown(Duration.ofSeconds(10))) {
                    jda.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                jda.shutdownNow();
            }
            log.info("THCBot đã dừng hoàn toàn.");
        }, "thcbot-shutdown"));

        log.info("THCBot đã sẵn sàng! Đăng nhập: {} ({} servers)",
                jda.getSelfUser().getName(), jda.getGuilds().size());
    }

    private static void configureDaveAudio(JDABuilder builder) {
        try {
            DaveFactory daveFactory = new NativeDaveFactory();
            DaveSessionFactory sessionFactory = new LDJDADaveSessionFactory(daveFactory);
            builder.setAudioModuleConfig(new AudioModuleConfig().withDaveSessionFactory(sessionFactory));
            log.info("Đã kích hoạt Discord DAVE E2EE voice session factory");
        } catch (Throwable t) {
            log.warn("Không khởi tạo được native DAVE session factory ({}). Voice có thể không kết nối được.",
                    t.getMessage());
        }
    }

    private static void syncCommands(JDA jda, BotConfig config, ServiceRegistry registry) {
        var defs = registry.commandRegistry().definitions();
        if (config.devGuildId().isPresent()) {
            long guildId = config.devGuildId().getAsLong();
            Guild devGuild = jda.getGuildById(guildId);
            if (devGuild != null) {
                devGuild.updateCommands().addCommands(defs).queue(
                        ok -> log.info("Đã sync {} slash commands vào dev guild {}", ok.size(), guildId),
                        err -> log.warn("Sync command vào dev guild {} thất bại: {}", guildId, err.getMessage())
                );
                return;
            }
            log.warn("Không tìm thấy DEV_GUILD_ID={}, chuyển sang sync global", guildId);
        }
        jda.updateCommands().addCommands(defs).queue(
                ok -> log.info("Đã sync {} slash commands global", ok.size()),
                err -> log.warn("Sync global commands thất bại: {}", err.getMessage())
        );
    }
}
