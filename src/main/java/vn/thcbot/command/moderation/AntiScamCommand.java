package vn.thcbot.command.moderation;

import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.ChannelType;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
import net.dv8tion.jda.api.interactions.commands.DefaultMemberPermissions;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import net.dv8tion.jda.api.interactions.commands.build.SubcommandData;
import net.dv8tion.jda.api.interactions.commands.build.SubcommandGroupData;
import vn.thcbot.antiscam.AntiScamService;
import vn.thcbot.antiscam.domain.UrlExtractor;
import vn.thcbot.antiscam.model.MessageSnapshot;
import vn.thcbot.antiscam.model.Verdict;
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.common.EmbedFactory;
import vn.thcbot.common.UserFacingException;
import vn.thcbot.config.AntiScamConfig;
import vn.thcbot.config.GuildSettings;
import vn.thcbot.persistence.GuildSettingsRepository;
import vn.thcbot.persistence.ModerationLogRepository;

import java.util.stream.Collectors;

/**
 * {@code /antiscam} — Configures per-guild anti-scam settings and tests sample messages.
 */
public final class AntiScamCommand implements SlashCommand {
    private final AntiScamConfig config;
    private final GuildSettingsRepository settingsRepo;
    private final ModerationLogRepository logRepo;
    private final AntiScamService antiScamService;

    public AntiScamCommand(
            AntiScamConfig config,
            GuildSettingsRepository settingsRepo,
            ModerationLogRepository logRepo,
            AntiScamService antiScamService
    ) {
        this.config = config;
        this.settingsRepo = settingsRepo;
        this.logRepo = logRepo;
        this.antiScamService = antiScamService;
    }

    @Override
    public SlashCommandData definition() {
        return Commands.slash("antiscam", "Quản lý cấu hình chống tin nhắn lừa đảo")
                .setDefaultPermissions(DefaultMemberPermissions.enabledFor(Permission.MANAGE_SERVER))
                .addSubcommands(
                        new SubcommandData("status", "Xem trạng thái, ngưỡng điểm và thống kê 24h"),
                        new SubcommandData("toggle", "Bật hoặc tắt anti-scam")
                                .addOption(OptionType.BOOLEAN, "enabled", "True để bật, False để tắt", true),
                        new SubcommandData("logchannel", "Đặt kênh nhận log anti-scam (bỏ trống để xóa)")
                                .addOption(OptionType.CHANNEL, "channel", "Kênh text nhận log", false),
                        new SubcommandData("banchannel", "Đặt kênh gửi thông báo khi có thành viên bị ban (bỏ trống để tắt)")
                                .addOption(OptionType.CHANNEL, "channel", "Kênh text nhận thông báo ban", false),
                        new SubcommandData("strict", "Bật/tắt chế độ nghiêm ngặt (giảm ngưỡng 15 điểm)")
                                .addOption(OptionType.BOOLEAN, "enabled", "True để bật, False để tắt", true),
                        new SubcommandData("test", "Chạy thử bộ lọc trên một đoạn text (không xử phạt)")
                                .addOption(OptionType.STRING, "text", "Nội dung tin nhắn cần kiểm tra", true)
                )
                .addSubcommandGroups(
                        new SubcommandGroupData("whitelist", "Quản lý role/kênh miễn trừ")
                                .addSubcommands(
                                        new SubcommandData("add", "Thêm role hoặc kênh vào whitelist")
                                                .addOption(OptionType.ROLE, "role", "Role được miễn trừ", false)
                                                .addOption(OptionType.CHANNEL, "channel", "Kênh được bỏ qua", false),
                                        new SubcommandData("remove", "Gỡ role hoặc kênh khỏi whitelist")
                                                .addOption(OptionType.ROLE, "role", "Role cần gỡ", false)
                                                .addOption(OptionType.CHANNEL, "channel", "Kênh cần gỡ", false)
                                ),
                        new SubcommandGroupData("domain", "Quản lý domain an toàn/block riêng của server")
                                .addSubcommands(
                                        new SubcommandData("allow", "Đánh dấu domain an toàn")
                                                .addOption(OptionType.STRING, "domain", "Tên miền (vd: example.com)", true),
                                        new SubcommandData("block", "Chặn domain trong server")
                                                .addOption(OptionType.STRING, "domain", "Tên miền cần chặn", true),
                                        new SubcommandData("remove", "Xóa domain khỏi danh sách riêng của server")
                                                .addOption(OptionType.STRING, "domain", "Tên miền cần xóa", true)
                                )
                );
    }

    @Override
    public void execute(CommandContext ctx) {
        String sub = ctx.event().getSubcommandName();
        String group = ctx.event().getSubcommandGroup();
        if ("test".equals(sub) && group == null) {
            if (!ctx.member().hasPermission(Permission.MESSAGE_MANAGE)
                    && !ctx.member().hasPermission(Permission.MANAGE_SERVER)) {
                throw new UserFacingException(ctx.messages().get("common.error.no_permission"));
            }
            handleTest(ctx);
            return;
        }

        if (!ctx.member().hasPermission(Permission.MANAGE_SERVER)) {
            throw new UserFacingException(ctx.messages().get("common.error.no_permission"));
        }

        if ("whitelist".equals(group)) {
            handleWhitelist(ctx, "add".equals(sub));
            return;
        }
        if ("domain".equals(group)) {
            handleDomain(ctx, sub);
            return;
        }

        long guildId = ctx.guild().getIdLong();
        switch (sub == null ? "" : sub) {
            case "status" -> handleStatus(ctx, guildId);
            case "toggle" -> {
                boolean enabled = ctx.getBoolean("enabled", true);
                settingsRepo.updateAntiscamEnabled(guildId, enabled);
                ctx.replySuccess("🛡️ Anti-Scam", "Đã **" + (enabled ? "BẬT" : "TẮT") + "** anti-scam cho server này.");
            }
            case "logchannel" -> {
                Long chId = parseOptionalTextChannelId(ctx);
                settingsRepo.updateModLogChannel(guildId, chId);
                ctx.replySuccess("🛡️ Kênh log", chId == null
                        ? "Đã xóa kênh log anti-scam."
                        : "Đã đặt kênh log anti-scam thành <#" + chId + ">.");
            }
            case "banchannel" -> {
                Long chId = parseOptionalTextChannelId(ctx);
                settingsRepo.updateBanNotifyChannel(guildId, chId);
                ctx.replySuccess("🔨 Kênh thông báo ban", chId == null
                        ? "Đã tắt gửi thông báo ban ra kênh công khai."
                        : "Đã đặt kênh thông báo ban thành <#" + chId + ">.");
            }
            case "strict" -> {
                boolean strict = ctx.getBoolean("enabled", false);
                settingsRepo.updateStrictMode(guildId, strict);
                ctx.replySuccess("🛡️ Strict mode",
                        "Đã **" + (strict ? "BẬT" : "TẮT") + "** chế độ nghiêm ngặt.");
            }
            default -> throw new UserFacingException("Subcommand không hợp lệ.");
        }
    }

    private void handleStatus(CommandContext ctx, long guildId) {
        GuildSettings settings = settingsRepo.get(guildId);
        ModerationLogRepository.Stats24h stats = logRepo.countLast24Hours(guildId);
        String logCh = settings.modLogChannelId().isPresent()
                ? "<#" + settings.modLogChannelId().getAsLong() + ">"
                : "Chưa đặt";
        String banCh = settings.banNotifyChannelId().isPresent()
                ? "<#" + settings.banNotifyChannelId().getAsLong() + ">"
                : "Chưa đặt";
        String thresholds = settings.effectiveSuspiciousThreshold(config) + " / "
                + settings.effectiveLikelyScamThreshold(config) + " / "
                + settings.effectiveScamThreshold(config);

        EmbedBuilder eb = EmbedFactory.builder(EmbedFactory.INFO)
                .setTitle("🛡️ Trạng thái Anti-Scam")
                .addField("Trạng thái", settings.isAntiscamEnabled(config) ? "Đang bật" : "Đang tắt", true)
                .addField("Strict mode", settings.strictMode() ? "Bật (-" + config.strictModeOffset() + ")" : "Tắt", true)
                .addField("Kênh log", logCh, true)
                .addField("Kênh thông báo ban", banCh, true)
                .addField("Ngưỡng (Suspicious / Likely / Scam)", thresholds, false)
                .addField("Miễn trừ", settings.whitelistRoleIds().size() + " role · "
                        + settings.ignoredChannelIds().size() + " kênh", true)
                .addField("Domain riêng", settings.allowedDomains().size() + " allow · "
                        + settings.blockedDomains().size() + " block", true)
                .addField("Xử lý 24h qua",
                        "Tổng: **" + stats.total() + "** (Suspicious: " + stats.suspicious()
                                + ", Likely: " + stats.likelyScam() + ", Scam: " + stats.scam() + ")",
                        false);
        ctx.replyEmbed(eb.build(), true);
    }

    private static Long parseOptionalTextChannelId(CommandContext ctx) {
        OptionMapping chOpt = ctx.getOption("channel").orElse(null);
        if (chOpt == null) {
            return null;
        }
        GuildChannel ch = chOpt.getAsChannel();
        if (ch.getType() != ChannelType.TEXT) {
            throw new UserFacingException("Vui lòng chọn một kênh text.");
        }
        return ch.getIdLong();
    }

    private void handleWhitelist(CommandContext ctx, boolean add) {
        long guildId = ctx.guild().getIdLong();
        OptionMapping roleOpt = ctx.getOption("role").orElse(null);
        OptionMapping chOpt = ctx.getOption("channel").orElse(null);
        if (roleOpt == null && chOpt == null) {
            throw new UserFacingException("Vui lòng chọn ít nhất một `role` hoặc `channel`.");
        }
        StringBuilder sb = new StringBuilder();
        if (roleOpt != null) {
            Role role = roleOpt.getAsRole();
            if (add) {
                settingsRepo.addWhitelist(guildId, GuildSettingsRepository.WhitelistType.ROLE, role.getIdLong());
                sb.append("Đã thêm role ").append(role.getAsMention()).append(" vào whitelist.\n");
            } else {
                settingsRepo.removeWhitelist(guildId, GuildSettingsRepository.WhitelistType.ROLE, role.getIdLong());
                sb.append("Đã gỡ role ").append(role.getAsMention()).append(" khỏi whitelist.\n");
            }
        }
        if (chOpt != null) {
            GuildChannel ch = chOpt.getAsChannel();
            if (add) {
                settingsRepo.addWhitelist(guildId, GuildSettingsRepository.WhitelistType.CHANNEL, ch.getIdLong());
                sb.append("Đã thêm kênh <#").append(ch.getIdLong()).append("> vào danh sách bỏ qua.");
            } else {
                settingsRepo.removeWhitelist(guildId, GuildSettingsRepository.WhitelistType.CHANNEL, ch.getIdLong());
                sb.append("Đã gỡ kênh <#").append(ch.getIdLong()).append("> khỏi danh sách bỏ qua.");
            }
        }
        ctx.replySuccess("🛡️ Whitelist", sb.toString().trim());
    }

    private void handleDomain(CommandContext ctx, String action) {
        long guildId = ctx.guild().getIdLong();
        String rawDomain = ctx.getString("domain").orElse("");
        String domain = UrlExtractor.normalizeDomain(rawDomain);
        if (domain.isEmpty() || !domain.contains(".")) {
            throw new UserFacingException("Tên miền không hợp lệ: `" + rawDomain + "`");
        }
        switch (action) {
            case "allow" -> {
                settingsRepo.setDomainRule(guildId, domain, GuildSettingsRepository.DomainListType.ALLOW, ctx.userId());
                ctx.replySuccess("🛡️ Domain", "Đã đánh dấu `" + domain + "` an toàn cho server này.");
            }
            case "block" -> {
                settingsRepo.setDomainRule(guildId, domain, GuildSettingsRepository.DomainListType.BLOCK, ctx.userId());
                ctx.replySuccess("🛡️ Domain", "Đã thêm `" + domain + "` vào blocklist của server này.");
            }
            case "remove" -> {
                boolean removed = settingsRepo.removeDomainRule(guildId, domain);
                ctx.replySuccess("🛡️ Domain", removed
                        ? "Đã xóa `" + domain + "` khỏi danh sách riêng."
                        : "Domain `" + domain + "` không có trong danh sách riêng.");
            }
            default -> throw new UserFacingException("Hành động không hợp lệ.");
        }
    }

    private void handleTest(CommandContext ctx) {
        String text = ctx.getString("text").orElse("");
        GuildSettings settings = settingsRepo.get(ctx.guild().getIdLong());
        MessageSnapshot snapshot = antiScamService.buildDryRunSnapshot(ctx.guild().getIdLong(), ctx.userId(), text);
        Verdict verdict = antiScamService.evaluate(snapshot, settings);

        String rules = verdict.signals().isEmpty()
                ? "Không có rule nào kích hoạt."
                : verdict.signals().stream()
                        .map(s -> "• `" + s.ruleId() + "` (+" + s.score() + "): " + s.reason())
                        .collect(Collectors.joining("\n"));

        EmbedBuilder eb = EmbedFactory.builder(EmbedFactory.INFO)
                .setTitle("🧪 Kết quả test Anti-Scam")
                .addField("Phán quyết", "**" + verdict.severity().name() + "**", true)
                .addField("Tổng điểm", String.valueOf(verdict.totalScore()), true)
                .addField("Chi tiết rule", rules, false);
        ctx.replyEmbed(eb.build(), true);
    }
}
