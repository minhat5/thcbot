package vn.thcbot.command;

import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import vn.thcbot.common.EmbedFactory;
import vn.thcbot.common.Messages;
import vn.thcbot.common.RateLimiter;
import vn.thcbot.common.SourceUnavailableException;
import vn.thcbot.common.UserFacingException;

import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registers all slash commands and dispatches interactions with cooldown checks, MDC logging, and error handling.
 */
public final class CommandRegistry {
    private static final Logger log = LoggerFactory.getLogger(CommandRegistry.class);

    private final Map<String, SlashCommand> commands = new LinkedHashMap<>();
    private final Map<String, RateLimiter> cooldownLimiters = new ConcurrentHashMap<>();
    private final Messages messages;

    public CommandRegistry(List<SlashCommand> commandList, Messages messages) {
        this.messages = messages;
        for (SlashCommand cmd : commandList) {
            String name = cmd.definition().getName();
            commands.put(name, cmd);
            Duration cd = cmd.cooldown();
            if (cd != null && !cd.isZero() && !cd.isNegative()) {
                double perSec = 1.0 / Math.max(0.1, cd.toMillis() / 1000.0);
                cooldownLimiters.put(name, new RateLimiter(perSec, 1.0));
            }
        }
    }

    public List<SlashCommandData> definitions() {
        return commands.values().stream().map(SlashCommand::definition).toList();
    }

    public Collection<SlashCommand> all() {
        return commands.values();
    }

    public void dispatch(SlashCommandInteractionEvent event) {
        String name = event.getName();
        SlashCommand cmd = commands.get(name);
        if (cmd == null) {
            return;
        }

        String guildStr = event.getGuild() != null ? String.valueOf(event.getGuild().getIdLong()) : "dm";
        String userStr = String.valueOf(event.getUser().getIdLong());
        try (var ignoredG = MDC.putCloseable("guild", guildStr);
             var ignoredU = MDC.putCloseable("user", userStr)) {

            if (cmd.guildOnly() && (event.getGuild() == null || event.getMember() == null)) {
                event.replyEmbeds(EmbedFactory.error(messages.get("common.error.guild_only")))
                        .setEphemeral(true)
                        .queue();
                return;
            }

            RateLimiter limiter = cooldownLimiters.get(name);
            if (limiter != null && !limiter.tryAcquire(event.getUser().getIdLong())) {
                long wait = limiter.remainingSeconds(event.getUser().getIdLong());
                event.replyEmbeds(EmbedFactory.error(messages.get("common.error.cooldown", wait)))
                        .setEphemeral(true)
                        .queue();
                return;
            }

            CommandContext ctx = new CommandContext(event, messages);
            cmd.execute(ctx);
        } catch (Throwable t) {
            handleException(event, name, t, messages);
        }
    }

    public static void handleException(
            SlashCommandInteractionEvent event,
            String commandName,
            Throwable raw,
            Messages messages
    ) {
        Throwable t = (raw instanceof CompletionException && raw.getCause() != null) ? raw.getCause() : raw;
        if (t instanceof UserFacingException || t instanceof SourceUnavailableException) {
            sendError(event, EmbedFactory.error(t.getMessage()));
            return;
        }
        String errId = UUID.randomUUID().toString().substring(0, 8);
        log.error("Lỗi không mong đợi khi chạy /{} [errorId={}, guild={}, user={}]",
                commandName,
                errId,
                event.getGuild() != null ? event.getGuild().getIdLong() : "dm",
                event.getUser().getIdLong(),
                t);
        sendError(event, EmbedFactory.error(messages.get("common.error.unexpected", errId)));
    }

    private static void sendError(SlashCommandInteractionEvent event, MessageEmbed embed) {
        if (event.isAcknowledged()) {
            event.getHook().editOriginalEmbeds(embed).queue(null, err -> {});
        } else {
            event.replyEmbeds(embed).setEphemeral(true).queue(null, err -> {});
        }
    }
}
