package vn.thcbot.listener;

import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.events.message.MessageUpdateEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import vn.thcbot.antiscam.AntiScamService;

/**
 * Thin JDA listener forwarding new and edited guild messages to {@link AntiScamService}.
 */
public final class MessageListener extends ListenerAdapter {
    private final AntiScamService antiScamService;

    public MessageListener(AntiScamService antiScamService) {
        this.antiScamService = antiScamService;
    }

    @Override
    public void onMessageReceived(MessageReceivedEvent event) {
        if (event.isFromGuild()) {
            antiScamService.handleMessage(event.getMessage(), false);
        }
    }

    @Override
    public void onMessageUpdate(MessageUpdateEvent event) {
        if (event.isFromGuild()) {
            antiScamService.handleMessage(event.getMessage(), true);
        }
    }
}
