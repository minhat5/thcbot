package vn.thcbot.command.music;

import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.music.MusicService;

/**
 * {@code /stop} — Stops playback, clears queue, and leaves voice (DJ).
 */
public final class StopCommand implements SlashCommand {
    private final MusicService musicService;

    public StopCommand(MusicService musicService) {
        this.musicService = musicService;
    }

    @Override
    public SlashCommandData definition() {
        return Commands.slash("stop", "Dừng phát nhạc, xóa hàng đợi và rời kênh (DJ)");
    }

    @Override
    public void execute(CommandContext ctx) {
        musicService.stop(ctx.guild(), ctx.member(), ctx.channel());
        ctx.replySuccess("⏹️ Đã dừng", ctx.messages().get("music.info.stopped"));
    }
}
