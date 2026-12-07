package vn.thcbot.antiscam.rule;

import vn.thcbot.antiscam.model.ExtractedUrl;
import vn.thcbot.antiscam.model.MessageSnapshot;
import vn.thcbot.antiscam.model.Signal;
import vn.thcbot.config.AntiScamConfig;
import vn.thcbot.config.GuildSettings;

import java.util.Optional;

/**
 * Flags a member's very first message in the guild when it contains an untrusted URL.
 */
public final class FirstMessageLinkRule implements DetectionRule {
    public static final String ID = "first-message-link";

    private final AntiScamConfig config;

    public FirstMessageLinkRule(AntiScamConfig config) {
        this.config = config;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Optional<Signal> evaluate(MessageSnapshot msg, GuildSettings settings) {
        if (!msg.firstMessageInGuild() || msg.urls().isEmpty()) {
            return Optional.empty();
        }
        for (ExtractedUrl url : msg.urls()) {
            String domain = url.normalizedDomain();
            if (!config.allowedDomains().contains(domain) && !settings.allowedDomains().contains(domain)) {
                return Optional.of(new Signal(
                        ID,
                        15,
                        "Tin nhắn đầu tiên trong server có chứa link",
                        false
                ));
            }
        }
        return Optional.empty();
    }
}
