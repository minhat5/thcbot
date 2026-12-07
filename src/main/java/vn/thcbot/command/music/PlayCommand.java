package vn.thcbot.command.music;

import com.sedmelluq.discord.lavaplayer.track.AudioTrackInfo;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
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
import vn.thcbot.music.model.PlayResult;

import java.time.Duration;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

/**
 * {@code /play} — Plays a YouTube/SoundCloud/Bandcamp track, playlist URL, or search keyword.
 */
public final class PlayCommand implements SlashCommand {
    private final MusicService musicService;
    private final MusicConfig config;

    public PlayCommand(MusicService musicService, MusicConfig config) {
        this.musicService = musicService;
        this.config = config;
    }

    @Override
    public SlashCommandData definition() {
        return Commands.slash("play", "Phát nhạc hoặc thêm danh sách phát từ link / từ khóa")
                .addOption(OptionType.STRING, "query", "Link bài hát, link playlist hoặc từ khóa tìm kiếm", true)
                .addOption(OptionType.BOOLEAN, "shuffle", "Trộn bài khi thêm playlist", false)
                .addOption(OptionType.BOOLEAN, "next", "Chèn lên đầu hàng đợi (chỉ DJ)", false);
    }

    @Override
    public Duration cooldown() {
        return config.commandCooldown();
    }

    @Override
    public void execute(CommandContext ctx) {
        String query = ctx.getString("query").orElse("").trim();
        boolean shuffle = ctx.getBoolean("shuffle", false);
        boolean playNext = ctx.getBoolean("next", false);

        ctx.defer();

        musicService.play(ctx.guild(), ctx.member(), ctx.channel(), query, shuffle, playNext)
                .whenComplete((result, error) -> {
                    if (error != null) {
                        CommandRegistry.handleException(ctx.event(), "play", error, ctx.messages());
                        return;
                    }
                    renderResult(ctx, result, playNext);
                });
    }

    private void renderResult(CommandContext ctx, PlayResult result, boolean playNext) {
        switch (result) {
            case PlayResult.TrackAdded t -> {
                AudioTrackInfo info = t.track().getInfo();
                String title = t.startedImmediately()
                        ? "🎶 " + ctx.messages().get("music.info.track_started")
                        : (playNext ? "⏭️ " + ctx.messages().get("music.info.track_added_next")
                                    : "➕ " + ctx.messages().get("music.info.track_added"));
                EmbedBuilder eb = EmbedFactory.builder(EmbedFactory.SUCCESS)
                        .setTitle(title)
                        .setDescription("**[" + info.title + "](" + info.uri + ")**\n"
                                + "Tác giả: **" + info.author + "** · ⏱ `" + TimeFormat.formatDuration(info.length) + "`")
                        .addField("Người yêu cầu", "<@" + ctx.userId() + ">", true);
                if (!t.startedImmediately()) {
                    eb.addField("Vị trí hàng đợi", "#" + t.queuePosition(), true);
                }
                t.notice().ifPresent(n -> eb.setFooter(n));
                if (info.artworkUrl != null && !info.artworkUrl.isBlank()) {
                    eb.setThumbnail(info.artworkUrl);
                }
                ctx.event().getHook().editOriginalEmbeds(eb.build()).queue();
            }
            case PlayResult.VideoWithPlaylistOffer vp -> {
                AudioTrackInfo info = vp.track().getInfo();
                String title = vp.startedImmediately()
                        ? "🎶 " + ctx.messages().get("music.info.track_started")
                        : "➕ " + ctx.messages().get("music.info.track_added");
                EmbedBuilder eb = EmbedFactory.builder(EmbedFactory.SUCCESS)
                        .setTitle(title)
                        .setDescription("**[" + info.title + "](" + info.uri + ")**\n"
                                + "Tác giả: **" + info.author + "** · ⏱ `" + TimeFormat.formatDuration(info.length) + "`\n"
                                + "Link này nằm trong một playlist — bấm nút bên dưới trong 60 giây nếu muốn thêm cả danh sách.")
                        .addField("Người yêu cầu", "<@" + ctx.userId() + ">", true);
                if (!vp.startedImmediately()) {
                    eb.addField("Vị trí hàng đợi", "#" + vp.queuePosition(), true);
                }
                if (info.artworkUrl != null && !info.artworkUrl.isBlank()) {
                    eb.setThumbnail(info.artworkUrl);
                }
                Button addPlaylistBtn = Button.primary("music:addpl:" + vp.offer().offerId(), "➕ Thêm cả playlist");
                ctx.event().getHook()
                        .editOriginalEmbeds(eb.build())
                        .setComponents(ActionRow.of(addPlaylistBtn))
                        .queue(ok -> ctx.event().getHook()
                                .editOriginalComponents(Collections.emptyList())
                                .queueAfter(config.addPlaylistButtonTimeout().toSeconds(), TimeUnit.SECONDS,
                                        null, err -> {}));
            }
            case PlayResult.PlaylistAdded pl ->
                    ctx.event().getHook().editOriginalEmbeds(MusicEmbeds.playlistAddedEmbed(pl, ctx.userId())).queue();
        }
    }
}
