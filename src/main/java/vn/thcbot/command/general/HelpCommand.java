package vn.thcbot.command.general;

import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import vn.thcbot.command.CommandContext;
import vn.thcbot.command.SlashCommand;
import vn.thcbot.common.EmbedFactory;

/**
 * {@code /help} — Summarizes bot commands and usage.
 */
public final class HelpCommand implements SlashCommand {
    @Override
    public SlashCommandData definition() {
        return Commands.slash("help", "Xem danh sách lệnh của bot");
    }

    @Override
    public boolean guildOnly() {
        return false;
    }

    @Override
    public void execute(CommandContext ctx) {
        EmbedBuilder eb = EmbedFactory.builder(EmbedFactory.INFO)
                .setTitle("📖 Hướng dẫn sử dụng THCBot")
                .addField("🎶 Phát nhạc",
                        "`/play <link|từ khóa> [shuffle] [next]` · `/search <từ khóa>`\n"
                                + "`/pause` · `/resume` · `/skip` · `/stop` · `/leave`\n"
                                + "`/queue [page]` · `/nowplaying` · `/remove <pos> [scope]`\n"
                                + "`/move <from> <to>` · `/shuffle` · `/loop <mode>` · `/volume <0-150>` · `/seek <mm:ss>`",
                        false)
                .addField("🛡️ Chống lừa đảo & Cấu hình server",
                        "`/antiscam status|toggle|logchannel|banchannel|strict|whitelist|domain|test`\n"
                                + "`/musicconfig status|djrole|volume|channel`",
                        false)
                .addField("⚙️ Khác", "`/ping` · `/help`", false);
        ctx.replyEmbed(eb.build(), true);
    }
}
