package vn.thcbot.command.music;

import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.music.MusicService;
import vn.thcbot.music.model.TrackRequest;

/**
 * {@code /move} — Moves a queued track to another position (DJ).
 */
public final class MoveCommand implements SlashCommand {
    private final MusicService musicService;

    public MoveCommand(MusicService musicService) {
        this.musicService = musicService;
    }

    @Override
    public SlashCommandData definition() {
        return Commands.slash("move", "Đổi vị trí bài hát trong hàng đợi (DJ)")
                .addOption(OptionType.INTEGER, "from", "Vị trí hiện tại", true)
                .addOption(OptionType.INTEGER, "to", "Vị trí mới", true);
    }

    @Override
    public void execute(CommandContext ctx) {
        int from = ctx.getInt("from").orElse(1);
        int to = ctx.getInt("to").orElse(1);
        TrackRequest moved = musicService.move(ctx.guild(), ctx.member(), ctx.channel(), from, to);
        ctx.replySuccess("↕️ Đã di chuyển",
                ctx.messages().get("music.info.moved", moved.track().getInfo().title, from, to));
    }
}
