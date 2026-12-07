package vn.thcbot.command.music;

import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.music.MusicService;
import vn.thcbot.music.model.LoopMode;

/**
 * {@code /loop} — Sets repeat mode ({@code off} / {@code track} / {@code queue}) (DJ).
 */
public final class LoopCommand implements SlashCommand {
    private final MusicService musicService;

    public LoopCommand(MusicService musicService) {
        this.musicService = musicService;
    }

    @Override
    public SlashCommandData definition() {
        OptionData mode = new OptionData(OptionType.STRING, "mode", "Chế độ lặp", true)
                .addChoice("Tắt (off)", "OFF")
                .addChoice("Lặp bài hiện tại (track)", "TRACK")
                .addChoice("Lặp cả hàng đợi (queue)", "QUEUE");
        return Commands.slash("loop", "Đặt chế độ lặp nhạc (DJ)").addOptions(mode);
    }

    @Override
    public void execute(CommandContext ctx) {
        String raw = ctx.getString("mode").orElse("OFF").toUpperCase();
        LoopMode mode = LoopMode.valueOf(raw);
        musicService.setLoop(ctx.guild(), ctx.member(), ctx.channel(), mode);
        ctx.replySuccess("🔁 Chế độ lặp", ctx.messages().get("music.info.loop_set", mode.labelVi()));
    }
}
