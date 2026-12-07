package vn.thcbot.command.music;

import com.sedmelluq.discord.lavaplayer.track.AudioTrackInfo;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.entities.MessageEmbed;
import vn.thcbot.common.EmbedFactory;
import vn.thcbot.common.TimeFormat;
import vn.thcbot.music.model.PlayResult;
import vn.thcbot.music.model.QueueSnapshot;
import vn.thcbot.music.model.TrackRequest;

import java.util.ArrayList;
import java.util.List;

/**
 * Shared embed and pagination builders for music commands and buttons.
 */
public final class MusicEmbeds {
    public static final int QUEUE_PAGE_SIZE = 10;

    private MusicEmbeds() {
    }

    public static MessageEmbed playlistAddedEmbed(PlayResult.PlaylistAdded pl, long userId) {
        AudioTrackInfo first = pl.firstTrack().getInfo();
        StringBuilder desc = new StringBuilder();
        desc.append("✅ Thêm: **").append(pl.addedCount()).append(" bài** · ⏱ Tổng: **")
                .append(TimeFormat.formatDuration(pl.totalDurationMs())).append("**\n");

        List<String> skipped = new ArrayList<>();
        if (pl.skippedUnavailable() > 0) {
            skipped.add(pl.skippedUnavailable() + " không khả dụng");
        }
        if (pl.skippedTooLong() > 0) {
            skipped.add(pl.skippedTooLong() + " quá dài");
        }
        if (pl.skippedDuplicate() > 0) {
            skipped.add(pl.skippedDuplicate() + " trùng");
        }
        if (pl.skippedQueueLimit() > 0) {
            skipped.add(pl.skippedQueueLimit() + " vượt giới hạn hàng đợi");
        }
        if (!skipped.isEmpty()) {
            desc.append("⚠️ Bỏ qua: ").append(String.join(" · ", skipped)).append("\n");
        }
        desc.append("▶️ Bài đầu: **").append(first.title).append("** — ").append(first.author).append("\n");
        desc.append("👤 Người thêm: <@").append(userId).append(">");

        EmbedBuilder eb = EmbedFactory.builder(EmbedFactory.SUCCESS)
                .setTitle("📃 Đã thêm playlist: " + pl.batch().playlistName())
                .setDescription(desc.toString());
        if (first.artworkUrl != null && !first.artworkUrl.isBlank()) {
            eb.setThumbnail(first.artworkUrl);
        }
        return eb.build();
    }

    public static MessageEmbed queueEmbed(QueueSnapshot snap, int requestedPage) {
        int totalUpcoming = snap.upcoming().size();
        int totalPages = Math.max(1, (int) Math.ceil((double) totalUpcoming / QUEUE_PAGE_SIZE));
        int page = Math.max(1, Math.min(requestedPage, totalPages));

        StringBuilder sb = new StringBuilder();
        if (snap.current().isPresent()) {
            TrackRequest cur = snap.current().get();
            AudioTrackInfo info = cur.track().getInfo();
            sb.append("**Đang phát:** [").append(info.title).append("](").append(info.uri).append(") `")
                    .append(TimeFormat.formatDuration(info.length)).append("` · <@").append(cur.requesterId()).append(">");
            if (snap.paused()) {
                sb.append(" *(Tạm dừng)*");
            }
            sb.append("\n\n");
        } else {
            sb.append("*Không có bài đang phát.*\n\n");
        }

        if (snap.upcoming().isEmpty()) {
            sb.append("*Hàng đợi trống.*");
        } else {
            int start = (page - 1) * QUEUE_PAGE_SIZE;
            int end = Math.min(totalUpcoming, start + QUEUE_PAGE_SIZE);
            for (int i = start; i < end; i++) {
                TrackRequest req = snap.upcoming().get(i);
                AudioTrackInfo info = req.track().getInfo();
                sb.append("`").append(i + 1).append(".` ")
                        .append(info.title)
                        .append(" `").append(TimeFormat.formatDuration(info.length)).append("`");
                if (req.batch().isPresent()) {
                    sb.append(" [📃 ").append(req.batch().get().playlistName()).append("]");
                }
                sb.append("\n");
            }
        }

        return EmbedFactory.builder(EmbedFactory.INFO)
                .setTitle("📜 Hàng đợi (" + totalUpcoming + " bài) · Trang " + page + "/" + totalPages)
                .setDescription(sb.toString())
                .setFooter("Lặp: " + snap.loopMode().labelVi() + " · Âm lượng: " + snap.volume() + "%")
                .build();
    }

    public static ActionRow queuePaginationRow(QueueSnapshot snap, int currentPage, long userId) {
        int totalPages = Math.max(1, (int) Math.ceil((double) snap.upcoming().size() / QUEUE_PAGE_SIZE));
        int page = Math.max(1, Math.min(currentPage, totalPages));
        Button prev = Button.secondary("queue:page:" + (page - 1) + ":" + userId, "◀")
                .withDisabled(page <= 1);
        Button next = Button.secondary("queue:page:" + (page + 1) + ":" + userId, "▶")
                .withDisabled(page >= totalPages);
        return ActionRow.of(prev, next);
    }
}
