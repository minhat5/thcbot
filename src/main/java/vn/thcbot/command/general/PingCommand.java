package vn.thcbot.command.general;

import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.SlashCommand;

/**
 * {@code /ping} — Displays gateway and REST latency.
 */
public final class PingCommand implements SlashCommand {
    @Override
    public SlashCommandData definition() {
        return Commands.slash("ping", "Kiểm tra độ trễ của bot");
    }

    @Override
    public boolean guildOnly() {
        return false;
    }

    @Override
    public void execute(CommandContext ctx) {
        long gatewayPing = ctx.event().getJDA().getGatewayPing();
        ctx.event().getJDA().getRestPing().queue(restPing ->
                ctx.replyInfo("🏓 Pong!",
                        "Gateway Ping: **" + gatewayPing + "ms**\nREST Ping: **" + restPing + "ms**"));
    }
}
