package vn.thcbot.command;

import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import vn.thcbot.common.EmbedFactory;
import vn.thcbot.common.Messages;

import java.util.Optional;
import java.util.OptionalInt;

/**
 * Thin wrapper around {@link SlashCommandInteractionEvent} providing safe helpers for replies and options.
 */
public final class CommandContext {
    private final SlashCommandInteractionEvent event;
    private final Messages messages;

    public CommandContext(SlashCommandInteractionEvent event, Messages messages) {
        this.event = event;
        this.messages = messages;
    }

    public SlashCommandInteractionEvent event() {
        return event;
    }

    public Guild guild() {
        return event.getGuild();
    }

    public Member member() {
        return event.getMember();
    }

    public GuildMessageChannel channel() {
        return event.getGuildChannel();
    }

    public long userId() {
        return event.getUser().getIdLong();
    }

    public Messages messages() {
        return messages;
    }

    public void defer() {
        event.deferReply().queue();
    }

    public void deferEphemeral() {
        event.deferReply(true).queue();
    }

    public void replyEmbed(MessageEmbed embed, boolean ephemeral) {
        if (event.isAcknowledged()) {
            event.getHook().editOriginalEmbeds(embed).queue();
        } else {
            event.replyEmbeds(embed).setEphemeral(ephemeral).queue();
        }
    }

    public void replySuccess(String title, String description) {
        replyEmbed(EmbedFactory.success(title, description), false);
    }

    public void replyInfo(String title, String description) {
        replyEmbed(EmbedFactory.info(title, description), false);
    }

    public void replyError(String description) {
        replyEmbed(EmbedFactory.error(description), true);
    }

    public Optional<String> getString(String name) {
        OptionMapping opt = event.getOption(name);
        return opt != null ? Optional.of(opt.getAsString()) : Optional.empty();
    }

    public boolean getBoolean(String name, boolean defaultVal) {
        OptionMapping opt = event.getOption(name);
        return opt != null ? opt.getAsBoolean() : defaultVal;
    }

    public OptionalInt getInt(String name) {
        OptionMapping opt = event.getOption(name);
        return opt != null ? OptionalInt.of(opt.getAsInt()) : OptionalInt.empty();
    }

    public Optional<OptionMapping> getOption(String name) {
        return Optional.ofNullable(event.getOption(name));
    }
}
