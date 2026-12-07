package vn.thcbot.command;

import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;

import java.time.Duration;

/**
 * Contract for all bot slash commands.
 */
public interface SlashCommand {
    SlashCommandData definition();

    void execute(CommandContext ctx);

    default Duration cooldown() {
        return Duration.ofSeconds(3);
    }

    default boolean guildOnly() {
        return true;
    }
}
