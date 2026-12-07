package vn.thcbot.common;

import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.MessageEmbed;

import java.awt.Color;
import java.time.Instant;

/**
 * Centralized embed builder enforcing consistent colors and layout across the bot.
 */
public final class EmbedFactory {
    public static final Color SUCCESS = new Color(0x2ECC71);
    public static final Color ERROR = new Color(0xE74C3C);
    public static final Color INFO = new Color(0x3498DB);
    public static final Color WARNING = new Color(0xF1C40F);
    public static final Color ORANGE = new Color(0xE67E22);

    private EmbedFactory() {
    }

    public static MessageEmbed success(String title, String description) {
        return base(SUCCESS, title, description).build();
    }

    public static MessageEmbed error(String description) {
        return base(ERROR, "❌ Lỗi", description).build();
    }

    public static MessageEmbed info(String title, String description) {
        return base(INFO, title, description).build();
    }

    public static MessageEmbed warning(String title, String description) {
        return base(WARNING, title, description).build();
    }

    public static EmbedBuilder builder(Color color) {
        return new EmbedBuilder()
                .setColor(color)
                .setTimestamp(Instant.now());
    }

    private static EmbedBuilder base(Color color, String title, String description) {
        EmbedBuilder eb = builder(color);
        if (title != null && !title.isBlank()) {
            eb.setTitle(title);
        }
        if (description != null && !description.isBlank()) {
            eb.setDescription(description);
        }
        return eb;
    }
}
