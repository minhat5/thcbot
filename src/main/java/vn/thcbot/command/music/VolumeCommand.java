package vn.thcbot.command.music;

import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.music.MusicService;

/**
 * {@code /volume} — Sets playback volume 0–150% (DJ).
 */
public final class VolumeCommand implements SlashCommand {
    private final MusicService musicService;

    public VolumeCommand(MusicService musicService) {
        this.musicService = musicService;
    }

    @Override
    public SlashCommandData definition() {
        OptionData level = new OptionData(OptionType.INTEGER, "level", "Âm lượng (0 - 150)", true)
                .setRequiredRange(0, 150);
        return Commands.slash("volume", "Chỉnh âm lượng phát nhạc (DJ)").addOptions(level);
    }

    @Override
    public void execute(CommandContext ctx) {
        int volume = ctx.getInt("level").orElse(60);
        musicService.setVolume(ctx.guild(), ctx.member(), ctx.channel(), volume);
        ctx.replySuccess("🔊 Âm lượng", ctx.messages().get("music.info.volume_set", volume));
    }
}
