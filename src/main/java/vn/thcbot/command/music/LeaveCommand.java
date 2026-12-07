package vn.thcbot.command.music;

import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.music.MusicService;

/**
 * {@code /leave} — Disconnects bot from voice channel (DJ).
 */
public final class LeaveCommand implements SlashCommand {
    private final MusicService musicService;

    public LeaveCommand(MusicService musicService) {
        this.musicService = musicService;
    }

    @Override
    public SlashCommandData definition() {
        return Commands.slash("leave", "Rời kênh voice (DJ)");
    }

    @Override
    public void execute(CommandContext ctx) {
        musicService.leave(ctx.guild(), ctx.member(), ctx.channel());
        ctx.replySuccess("👋 Đã rời kênh", ctx.messages().get("music.info.left"));
    }
}
