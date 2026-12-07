package vn.thcbot.antiscam.rule;

import vn.thcbot.antiscam.model.ExtractedUrl;
import vn.thcbot.antiscam.model.MessageSnapshot;
import vn.thcbot.antiscam.model.Signal;
import vn.thcbot.config.GuildSettings;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Rule detecting Discord invite links to external servers.
 */
public final class InviteLinkRule implements DetectionRule {
    public static final String ID = "invite-link";
    private static final Pattern INVITE_PATTERN = Pattern.compile(
            "(?i)(?:https?://)?(?:discord\\.gg/[a-z0-9-]+|discord(?:app)?\\.com/invite/[a-z0-9-]+)");

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Optional<Signal> evaluate(MessageSnapshot msg, GuildSettings settings) {
        for (ExtractedUrl url : msg.urls()) {
            if (INVITE_PATTERN.matcher(url.rawUrl()).find()) {
                return Optional.of(new Signal(
                        ID,
                        25,
                        "Chứa link mời server Discord: " + url.rawUrl(),
                        false
                ));
            }
        }
        if (msg.normalizedText() != null && INVITE_PATTERN.matcher(msg.normalizedText()).find()) {
            return Optional.of(new Signal(
                    ID,
                    25,
                    "Chứa link mời server Discord",
                    false
            ));
        }
        return Optional.empty();
    }
}
