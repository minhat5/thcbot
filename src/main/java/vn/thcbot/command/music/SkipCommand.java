package vn.thcbot.command.music;

import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.music.MusicService;
import vn.thcbot.music.TrackScheduler;

/**
 * {@code /skip} — Skips immediately for requester/DJ, or records a vote skip.
 */
public final class SkipCommand implements SlashCommand {
    private final MusicService musicService;

    public SkipCommand(MusicService musicService) {
        this.musicService = musicService;
    }

    @Override
    public SlashCommandData definition() {
        return Commands.slash("skip", "Bỏ qua bài đang phát (hoặc bỏ phiếu skip)");
    }

    @Override
    public void execute(CommandContext ctx) {
        TrackScheduler.SkipVoteResult res = musicService.skip(ctx.guild(), ctx.member(), ctx.channel());
        if (res.skippedNow()) {
            String msg = res.requiredVotes() > 1
                    ? ctx.messages().get("music.info.vote_skipped", res.currentVotes(), res.requiredVotes())
                    : ctx.messages().get("music.info.skipped", res.trackTitle());
            ctx.replySuccess("⏭️ Đã bỏ qua", msg);
        } else {
            ctx.replyInfo("🗳️ Bỏ phiếu skip",
                    ctx.messages().get("music.info.vote_recorded", res.currentVotes(), res.requiredVotes()));
        }
    }
}
