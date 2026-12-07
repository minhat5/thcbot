package vn.thcbot.command.music;

import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.music.MusicService;

/**
 * {@code /resume} — Resumes paused playback.
 */
public final class ResumeCommand implements SlashCommand {
    private final MusicService musicService;

    public ResumeCommand(MusicService musicService) {
        this.musicService = musicService;
    }

    @Override
    public SlashCommandData definition() {
        return Commands.slash("resume", "Tiếp tục phát nhạc");
    }

    @Override
    public void execute(CommandContext ctx) {
        musicService.resume(ctx.guild(), ctx.member(), ctx.channel());
        ctx.replySuccess("▶️ Tiếp tục", ctx.messages().get("music.info.resumed"));
    }
}
