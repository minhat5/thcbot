package vn.thcbot.command.music;

import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.music.MusicService;

/**
 * {@code /pause} — Pauses playback.
 */
public final class PauseCommand implements SlashCommand {
    private final MusicService musicService;

    public PauseCommand(MusicService musicService) {
        this.musicService = musicService;
    }

    @Override
    public SlashCommandData definition() {
        return Commands.slash("pause", "Tạm dừng phát nhạc");
    }

    @Override
    public void execute(CommandContext ctx) {
        musicService.pause(ctx.guild(), ctx.member(), ctx.channel());
        ctx.replySuccess("⏸️ Tạm dừng", ctx.messages().get("music.info.paused"));
    }
}
