package vn.thcbot.command.general;

import dev.lavalink.youtube.clients.Web;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import net.dv8tion.jda.api.interactions.commands.build.SubcommandData;
import vn.thcbot.antiscam.domain.DomainBlocklist;
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.common.EmbedFactory;
import vn.thcbot.common.UserFacingException;
import vn.thcbot.config.BotConfig;
import vn.thcbot.music.MusicService;
import vn.thcbot.music.source.AudioSourceFactory;
import vn.thcbot.music.source.SourceHealthMonitor;
import vn.thcbot.persistence.ModerationLogRepository;

/**
 * {@code /admin} — Owner-only diagnostics and runtime YouTube poToken update.
 */
public final class AdminCommand implements SlashCommand {
    private final BotConfig botConfig;
    private final MusicService musicService;
    private final DomainBlocklist blocklist;
    private final ModerationLogRepository logRepo;

    public AdminCommand(
            BotConfig botConfig,
            MusicService musicService,
            DomainBlocklist blocklist,
            ModerationLogRepository logRepo
    ) {
        this.botConfig = botConfig;
        this.musicService = musicService;
        this.blocklist = blocklist;
        this.logRepo = logRepo;
    }

    @Override
    public SlashCommandData definition() {
        return Commands.slash("admin", "Lệnh quản trị của chủ bot")
                .addSubcommands(
                        new SubcommandData("health", "Xem tình trạng hệ thống, YouTube circuit breaker và cache"),
                        new SubcommandData("potoken", "Cập nhật poToken + visitorData cho YouTube Web client không cần restart")
                                .addOption(OptionType.STRING, "potoken", "poToken mới", true)
                                .addOption(OptionType.STRING, "visitordata", "visitorData mới", true)
                );
    }

    @Override
    public boolean guildOnly() {
        return false;
    }

    @Override
    public void execute(CommandContext ctx) {
        if (botConfig.ownerId().isEmpty() || ctx.userId() != botConfig.ownerId().getAsLong()) {
            throw new UserFacingException(ctx.messages().get("common.error.owner_only"));
        }

        String sub = ctx.event().getSubcommandName();
        switch (sub == null ? "" : sub) {
            case "health" -> handleHealth(ctx);
            case "potoken" -> {
                String po = ctx.getString("potoken").orElse("").trim();
                String vd = ctx.getString("visitordata").orElse("").trim();
                Web.setPoTokenAndVisitorData(po, vd);
                ctx.replyEmbed(EmbedFactory.success("🔑 Đã cập nhật poToken",
                        "Đã cập nhật poToken và visitorData trong bộ nhớ runtime."), true);
            }
            default -> throw new UserFacingException("Subcommand không hợp lệ.");
        }
    }

    private void handleHealth(CommandContext ctx) {
        var jda = ctx.event().getJDA();
        SourceHealthMonitor.HealthSnapshot yt = musicService.youtubeHealth();
        var cache = musicService.searchCache();
        int scamCount24h = logRepo.countAllLast24Hours();
        Runtime rt = Runtime.getRuntime();
        long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        long maxMb = rt.maxMemory() / (1024 * 1024);

        EmbedBuilder eb = EmbedFactory.builder(EmbedFactory.INFO)
                .setTitle("🩺 THCBot Health")
                .addField("Gateway / Guilds", jda.getGatewayPing() + "ms · " + jda.getGuilds().size() + " servers", true)
                .addField("Player đang phát", String.valueOf(musicService.activePlayerCount()), true)
                .addField("RAM JVM", usedMb + " / " + maxMb + " MB", true)
                .addField("YouTube Circuit Breaker",
                        "Trạng thái: **" + yt.state() + "**\nOK: " + yt.successCount()
                                + " · Block fail: " + yt.blockFailureCount()
                                + " · Other fail: " + yt.otherFailureCount(),
                        false)
                .addField("Search Cache",
                        String.format("%.1f%% hit (%d hits / %d misses)",
                                cache.searchHitRate() * 100.0, cache.searchHits(), cache.searchMisses()),
                        true)
                .addField("Anti-Scam",
                        "Blocklist: " + blocklist.size() + " domains\nXử lý 24h: " + scamCount24h,
                        true)
                .setFooter("YouTube Source: " + AudioSourceFactory.youtubeSourceVersion());
        ctx.replyEmbed(eb.build(), true);
    }
}
