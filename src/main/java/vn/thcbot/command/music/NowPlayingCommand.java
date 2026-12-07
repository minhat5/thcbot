package vn.thcbot.command.music;

import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.common.UserFacingException;
import vn.thcbot.music.GuildMusicManager;
import vn.thcbot.music.MusicService;
import vn.thcbot.music.model.TrackRequest;

/**
 * {@code /nowplaying} — Shows the currently playing track with progress bar and playlist info.
 */
public final class NowPlayingCommand implements SlashCommand {
    private final MusicService musicService;

    public NowPlayingCommand(MusicService musicService) {
        this.musicService = musicService;
    }

    @Override
    public SlashCommandData definition() {
        return Commands.slash("nowplaying", "Xem thông tin bài hát đang phát");
    }

    @Override
    public void execute(CommandContext ctx) {
        GuildMusicManager mgr = musicService.getManager(ctx.guild().getIdLong())
                .orElseThrow(() -> new UserFacingException(ctx.messages().get("music.error.nothing_playing")));
        TrackRequest cur = mgr.scheduler().snapshot().current()
                .orElseThrow(() -> new UserFacingException(ctx.messages().get("music.error.nothing_playing")));
        ctx.replyEmbed(musicService.buildNowPlayingEmbed(mgr, cur), false);
    }
}
