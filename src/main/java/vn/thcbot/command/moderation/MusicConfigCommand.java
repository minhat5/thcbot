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
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.common.EmbedFactory;
import vn.thcbot.common.UserFacingException;
import vn.thcbot.config.GuildSettings;
import vn.thcbot.config.MusicConfig;
import vn.thcbot.persistence.GuildSettingsRepository;

/**
 * {@code /musicconfig} — Configures per-guild DJ role, default volume, and restricted music text channel.
 */
public final class MusicConfigCommand implements SlashCommand {
    private final MusicConfig musicConfig;
    private final GuildSettingsRepository settingsRepo;

    public MusicConfigCommand(MusicConfig musicConfig, GuildSettingsRepository settingsRepo) {
        this.musicConfig = musicConfig;
        this.settingsRepo = settingsRepo;
    }

    @Override
    public SlashCommandData definition() {
        return Commands.slash("musicconfig", "Cấu hình nhạc riêng cho server")
                .setDefaultPermissions(DefaultMemberPermissions.enabledFor(Permission.MANAGE_SERVER))
                .addSubcommands(
                        new SubcommandData("status", "Xem cấu hình nhạc hiện tại của server"),
                        new SubcommandData("djrole", "Đặt role DJ (bỏ trống để xóa)")
                                .addOption(OptionType.ROLE, "role", "Role DJ", false),
                        new SubcommandData("volume", "Đặt âm lượng mặc định (0-150)")
                                .addOptions(new OptionData(OptionType.INTEGER, "level", "Âm lượng", true)
                                        .setRequiredRange(0, 150)),
                        new SubcommandData("channel", "Giới hạn kênh text được dùng lệnh nhạc (bỏ trống để mở tất cả)")
                                .addOption(OptionType.CHANNEL, "channel", "Kênh text", false)
                );
    }

    @Override
    public void execute(CommandContext ctx) {
        if (!ctx.member().hasPermission(Permission.MANAGE_SERVER)) {
            throw new UserFacingException(ctx.messages().get("common.error.no_permission"));
        }
        long guildId = ctx.guild().getIdLong();
        String sub = ctx.event().getSubcommandName();
        switch (sub == null ? "" : sub) {
            case "status" -> {
                GuildSettings s = settingsRepo.get(guildId);
                EmbedBuilder eb = EmbedFactory.builder(EmbedFactory.INFO)
                        .setTitle("🎛️ Cấu hình nhạc server")
                        .addField("DJ Role", s.djRoleId().isPresent() ? "<@&" + s.djRoleId().getAsLong() + ">" : "Chưa đặt", true)
                        .addField("Âm lượng mặc định", s.effectiveVolume(musicConfig) + "%", true)
                        .addField("Kênh nhạc", s.musicChannelId().isPresent() ? "<#" + s.musicChannelId().getAsLong() + ">" : "Mọi kênh", true);
                ctx.replyEmbed(eb.build(), true);
            }
            case "djrole" -> {
                OptionMapping opt = ctx.getOption("role").orElse(null);
                if (opt == null) {
                    settingsRepo.updateDjRole(guildId, null);
                    ctx.replySuccess("🎛️ DJ Role", "Đã xóa DJ role của server.");
                } else {
                    Role r = opt.getAsRole();
                    settingsRepo.updateDjRole(guildId, r.getIdLong());
                    ctx.replySuccess("🎛️ DJ Role", "Đã đặt DJ role thành " + r.getAsMention() + ".");
                }
            }
            case "volume" -> {
                int vol = ctx.getInt("level").orElse(musicConfig.defaultVolume());
                settingsRepo.updateDefaultVolume(guildId, vol);
                ctx.replySuccess("🎛️ Âm lượng mặc định", "Đã đặt âm lượng mặc định thành **" + vol + "%**.");
            }
            case "channel" -> {
                OptionMapping opt = ctx.getOption("channel").orElse(null);
                if (opt == null) {
                    settingsRepo.updateMusicChannel(guildId, null);
                    ctx.replySuccess("🎛️ Kênh nhạc", "Đã mở lại lệnh nhạc ở mọi kênh.");
                } else {
                    GuildChannel ch = opt.getAsChannel();
                    if (ch.getType() != ChannelType.TEXT) {
                        throw new UserFacingException("Vui lòng chọn một kênh text.");
                    }
                    settingsRepo.updateMusicChannel(guildId, ch.getIdLong());
                    ctx.replySuccess("🎛️ Kênh nhạc", "Đã giới hạn lệnh nhạc tại <#" + ch.getIdLong() + ">.");
                }
            }
            default -> throw new UserFacingException("Subcommand không hợp lệ.");
        }
    }
}
