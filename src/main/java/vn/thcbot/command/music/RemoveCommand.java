package vn.thcbot.command.music;

import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.music.MusicService;
import vn.thcbot.music.TrackScheduler;

/**
 * {@code /remove} — Removes a single track or an entire playlist batch from the queue.
 */
public final class RemoveCommand implements SlashCommand {
    private final MusicService musicService;

    public RemoveCommand(MusicService musicService) {
        this.musicService = musicService;
    }

    @Override
    public SlashCommandData definition() {
        OptionData scope = new OptionData(OptionType.STRING, "scope", "Xóa 1 bài hay toàn bộ playlist", false)
                .addChoice("Chỉ bài này (track)", "track")
                .addChoice("Toàn bộ playlist (playlist)", "playlist");
        return Commands.slash("remove", "Xóa bài hát hoặc toàn bộ playlist khỏi hàng đợi")
                .addOption(OptionType.INTEGER, "position", "Vị trí trong hàng đợi", true)
                .addOptions(scope);
    }

    @Override
    public void execute(CommandContext ctx) {
        int pos = ctx.getInt("position").orElse(1);
        boolean playlistScope = "playlist".equalsIgnoreCase(ctx.getString("scope").orElse("track"));
        TrackScheduler.RemoveResult res = musicService.remove(
                ctx.guild(), ctx.member(), ctx.channel(), pos, playlistScope);
        String name = res.titleOrPlaylistName().orElse("");
        String msg = res.playlistScope()
                ? ctx.messages().get("music.info.removed_playlist", res.removedCount(), name)
                : ctx.messages().get("music.info.removed_track", name);
        ctx.replySuccess("🗑️ Đã xóa", msg);
    }
}
