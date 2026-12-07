package vn.thcbot.command.music;

import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.music.MusicService;
import vn.thcbot.music.model.QueueSnapshot;

/**
 * {@code /queue} — Displays paginated queue (10 items per page) with prev/next buttons.
 */
public final class QueueCommand implements SlashCommand {
    private final MusicService musicService;

    public QueueCommand(MusicService musicService) {
        this.musicService = musicService;
    }

    @Override
    public SlashCommandData definition() {
        return Commands.slash("queue", "Xem danh sách bài hát đang chờ")
                .addOption(OptionType.INTEGER, "page", "Số trang", false);
    }

    @Override
    public void execute(CommandContext ctx) {
        int page = ctx.getInt("page").orElse(1);
        QueueSnapshot snap = musicService.getQueue(ctx.guild());
        MessageEmbed embed = MusicEmbeds.queueEmbed(snap, page);
        ctx.event().replyEmbeds(embed)
                .addComponents(MusicEmbeds.queuePaginationRow(snap, page, ctx.userId()))
                .queue();
    }
}
