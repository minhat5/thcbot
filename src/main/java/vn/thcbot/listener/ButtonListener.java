package vn.thcbot.listener;

import com.sedmelluq.discord.lavaplayer.track.AudioTrackInfo;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.StringSelectInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import vn.thcbot.antiscam.action.ModLogPublisher;
import vn.thcbot.command.music.MusicEmbeds;
import vn.thcbot.common.EmbedFactory;
import vn.thcbot.common.Messages;
import vn.thcbot.common.SourceUnavailableException;
import vn.thcbot.common.TimeFormat;
import vn.thcbot.common.UserFacingException;
import vn.thcbot.music.MusicService;
import vn.thcbot.music.model.PlayResult;
import vn.thcbot.music.model.QueueSnapshot;

import java.util.Collections;
import java.util.concurrent.CompletionException;

/**
 * Thin listener routing button and select-menu interactions to {@link MusicService} or {@link ModLogPublisher}.
 */
public final class ButtonListener extends ListenerAdapter {
    private final MusicService musicService;
    private final ModLogPublisher modLogPublisher;
    private final Messages messages;

    public ButtonListener(MusicService musicService, ModLogPublisher modLogPublisher, Messages messages) {
        this.musicService = musicService;
        this.modLogPublisher = modLogPublisher;
        this.messages = messages;
    }

    @Override
    public void onButtonInteraction(ButtonInteractionEvent event) {
        String id = event.getComponentId();
        try {
            if (id.startsWith("antiscam:")) {
                modLogPublisher.handleButton(event);
            } else if (id.startsWith("music:addpl:")) {
                handleAddPlaylistButton(event, id.substring("music:addpl:".length()));
            } else if (id.startsWith("queue:page:")) {
                handleQueuePageButton(event, id);
            }
        } catch (UserFacingException | SourceUnavailableException e) {
            replyEphemeralError(event, e.getMessage());
        } catch (Exception e) {
            replyEphemeralError(event, "Không xử lý được thao tác này.");
        }
    }

    @Override
    public void onStringSelectInteraction(StringSelectInteractionEvent event) {
        String id = event.getComponentId();
        if (!id.startsWith("search:pick:")) {
            return;
        }
        String[] parts = id.split(":", 4);
        if (parts.length < 4 || event.getGuild() == null || event.getMember() == null) {
            return;
        }
        String sessionId = parts[2];
        long ownerUserId = Long.parseLong(parts[3]);
        if (event.getUser().getIdLong() != ownerUserId) {
            event.replyEmbeds(EmbedFactory.error(messages.get("music.error.button_not_owner")))
                    .setEphemeral(true)
                    .queue();
            return;
        }
        try {
            int idx = Integer.parseInt(event.getValues().getFirst());
            PlayResult.TrackAdded res = musicService.pickSearchResult(
                    event.getGuild(), event.getMember(), event.getGuildChannel(), sessionId, idx);
            AudioTrackInfo info = res.track().getInfo();
            String title = res.startedImmediately()
                    ? "🎶 " + messages.get("music.info.track_started")
                    : "➕ " + messages.get("music.info.track_added");
            EmbedBuilder eb = EmbedFactory.builder(EmbedFactory.SUCCESS)
                    .setTitle(title)
                    .setDescription("**[" + info.title + "](" + info.uri + ")**\n"
                            + "Tác giả: **" + info.author + "** · ⏱ `" + TimeFormat.formatDuration(info.length) + "`")
                    .addField("Người yêu cầu", "<@" + event.getUser().getIdLong() + ">", true);
            if (!res.startedImmediately()) {
                eb.addField("Vị trí hàng đợi", "#" + res.queuePosition(), true);
            }
            event.editMessageEmbeds(eb.build())
                    .setComponents(Collections.emptyList())
                    .queue();
        } catch (UserFacingException e) {
            event.replyEmbeds(EmbedFactory.error(e.getMessage())).setEphemeral(true).queue();
        }
    }

    private void handleAddPlaylistButton(ButtonInteractionEvent event, String offerId) {
        if (event.getGuild() == null || event.getMember() == null) {
            return;
        }
        event.deferReply().queue();
        musicService.acceptPlaylistOffer(event.getGuild(), event.getMember(), offerId)
                .whenComplete((pl, rawErr) -> {
                    if (rawErr != null) {
                        Throwable err = (rawErr instanceof CompletionException && rawErr.getCause() != null)
                                ? rawErr.getCause() : rawErr;
                        String msg = (err instanceof UserFacingException || err instanceof SourceUnavailableException)
                                ? err.getMessage()
                                : "Không thể tải playlist.";
                        event.getHook().editOriginalEmbeds(EmbedFactory.error(msg)).queue();
                        return;
                    }
                    event.getMessage().editMessageComponents(Collections.emptyList()).queue(null, e -> {});
                    event.getHook().editOriginalEmbeds(MusicEmbeds.playlistAddedEmbed(pl, event.getUser().getIdLong()))
                            .queue();
                });
    }

    private void handleQueuePageButton(ButtonInteractionEvent event, String id) {
        if (event.getGuild() == null) {
            return;
        }
        String[] parts = id.split(":", 4);
        if (parts.length < 4) {
            return;
        }
        int page = Integer.parseInt(parts[2]);
        long ownerId = Long.parseLong(parts[3]);
        if (event.getUser().getIdLong() != ownerId) {
            event.replyEmbeds(EmbedFactory.error(messages.get("music.error.button_not_owner")))
                    .setEphemeral(true)
                    .queue();
            return;
        }
        QueueSnapshot snap = musicService.getQueue(event.getGuild());
        event.editMessageEmbeds(MusicEmbeds.queueEmbed(snap, page))
                .setComponents(MusicEmbeds.queuePaginationRow(snap, page, ownerId))
                .queue();
    }

    private static void replyEphemeralError(ButtonInteractionEvent event, String message) {
        if (event.isAcknowledged()) {
            event.getHook().sendMessageEmbeds(EmbedFactory.error(message)).setEphemeral(true).queue(null, e -> {});
        } else {
            event.replyEmbeds(EmbedFactory.error(message)).setEphemeral(true).queue(null, e -> {});
        }
    }
}
