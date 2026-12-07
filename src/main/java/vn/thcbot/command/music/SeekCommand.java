package vn.thcbot.command.music;

import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.common.TimeFormat;
import vn.thcbot.music.MusicService;

/**
 * {@code /seek} — Seeks the current track to {@code mm:ss} or seconds (DJ).
 */
public final class SeekCommand implements SlashCommand {
    private final MusicService musicService;

    public SeekCommand(MusicService musicService) {
        this.musicService = musicService;
    }

    @Override
    public SlashCommandData definition() {
        return Commands.slash("seek", "Tua bài hát đang phát (DJ)")
                .addOption(OptionType.STRING, "timestamp", "Thời điểm muốn tua (vd: 1:30 hoặc 90)", true);
    }

    @Override
    public void execute(CommandContext ctx) {
        String ts = ctx.getString("timestamp").orElse("");
        long posMs = musicService.seek(ctx.guild(), ctx.member(), ctx.channel(), ts);
        ctx.replySuccess("⏩ Đã tua", ctx.messages().get("music.info.seeked", TimeFormat.formatDuration(posMs)));
    }
}
