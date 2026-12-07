package vn.thcbot.common;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * Loads localized user-facing message templates from {@code messages_vi.properties}.
 */
public final class Messages {
    private final Properties props = new Properties();

    public Messages() {
        this("/messages_vi.properties");
    }

    public Messages(String resourcePath) {
        try (InputStream is = Messages.class.getResourceAsStream(resourcePath)) {
            if (is == null) {
                throw new IllegalStateException("Missing resource file: " + resourcePath);
            }
            try (InputStreamReader reader = new InputStreamReader(is, StandardCharsets.UTF_8)) {
                props.load(reader);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load messages from " + resourcePath, e);
        }
    }

    /**
     * Returns the formatted message for {@code key}, substituting {@code {0}}, {@code {1}}, ... placeholders.
     */
    public String get(String key, Object... args) {
        String template = props.getProperty(key);
        if (template == null) {
            return key;
        }
        if (args == null || args.length == 0) {
            return template;
        }
        String result = template;
        for (int i = 0; i < args.length; i++) {
            String replacement = args[i] == null ? "" : String.valueOf(args[i]);
            result = result.replace("{" + i + "}", replacement);
        }
        return result;
    }
}
