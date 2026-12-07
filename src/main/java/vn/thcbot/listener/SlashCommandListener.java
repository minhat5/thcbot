package vn.thcbot.listener;

import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import vn.thcbot.command.CommandRegistry;

/**
 * Thin JDA listener routing slash command events to {@link CommandRegistry}.
 */
public final class SlashCommandListener extends ListenerAdapter {
    private final CommandRegistry registry;

    public SlashCommandListener(CommandRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
        registry.dispatch(event);
    }
}
