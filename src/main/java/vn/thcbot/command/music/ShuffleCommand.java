package vn.thcbot.command.music;

import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.music.MusicService;

/**
 * {@code /shuffle} — Shuffles the upcoming queue (DJ).
 */
public final class ShuffleCommand implements SlashCommand {
    private final MusicService musicService;

    public ShuffleCommand(MusicService musicService) {
        this.musicService = musicService;
    }

    @Override
    public SlashCommandData definition() {
        return Commands.slash("shuffle", "Trộn ngẫu nhiên hàng đợi (DJ)");
    }

    @Override
    public void execute(CommandContext ctx) {
        int count = musicService.shuffle(ctx.guild(), ctx.member(), ctx.channel());
        ctx.replySuccess("🔀 Đã trộn", ctx.messages().get("music.info.shuffled", count));
    }
}
