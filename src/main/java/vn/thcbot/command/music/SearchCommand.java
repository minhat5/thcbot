package vn.thcbot.command.music;

import com.sedmelluq.discord.lavaplayer.track.AudioTrack;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackInfo;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.CommandRegistry;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.common.EmbedFactory;
import vn.thcbot.common.TimeFormat;
import vn.thcbot.config.MusicConfig;
import vn.thcbot.music.MusicService;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * {@code /search} — Searches YouTube and presents up to 5 tracks in a select menu.
 */
public final class SearchCommand implements SlashCommand {
    private final MusicService musicService;
    private final MusicConfig config;

    public SearchCommand(MusicService musicService, MusicConfig config) {
        this.musicService = musicService;
        this.config = config;
    }

    @Override
    public SlashCommandData definition() {
        return Commands.slash("search", "Tìm kiếm 5 kết quả trên YouTube để chọn phát")
                .addOption(OptionType.STRING, "query", "Từ khóa tìm kiếm", true);
    }

    @Override
    public Duration cooldown() {
        return config.commandCooldown();
    }

    @Override
    public void execute(CommandContext ctx) {
        String query = ctx.getString("query").orElse("").trim();
        String sessionId = UUID.randomUUID().toString().substring(0, 12);
        ctx.defer();

        musicService.searchTop5(ctx.guild(), ctx.member(), ctx.channel(), query, sessionId)
                .whenComplete((tracks, error) -> {
                    if (error != null) {
                        CommandRegistry.handleException(ctx.event(), "search", error, ctx.messages());
                        return;
                    }
                    renderChoices(ctx, sessionId, query, tracks);
                });
    }

    private void renderChoices(CommandContext ctx, String sessionId, String query, List<AudioTrack> tracks) {
        StringBuilder sb = new StringBuilder();
        StringSelectMenu.Builder menu = StringSelectMenu.create("search:pick:" + sessionId + ":" + ctx.userId())
                .setPlaceholder("Chọn bài hát muốn phát...");

        for (int i = 0; i < tracks.size(); i++) {
            AudioTrackInfo info = tracks.get(i).getInfo();
            String dur = TimeFormat.formatDuration(info.length);
            sb.append("`").append(i + 1).append(".` **").append(info.title).append("** — ")
                    .append(info.author).append(" `").append(dur).append("`\n");
            String label = (i + 1) + ". " + truncate(info.title, 90);
            String desc = truncate(info.author + " · " + dur, 95);
            menu.addOption(label, String.valueOf(i), desc);
        }

        ctx.event().getHook()
                .editOriginalEmbeds(EmbedFactory.info("🔍 Kết quả cho: " + query, sb.toString()))
                .setComponents(ActionRow.of(menu.build()))
                .queue();
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }
}
