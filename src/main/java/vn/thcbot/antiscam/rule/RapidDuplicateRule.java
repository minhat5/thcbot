package vn.thcbot.antiscam.rule;

import vn.thcbot.antiscam.model.FingerprintEvent;
import vn.thcbot.antiscam.model.MessageSnapshot;
import vn.thcbot.antiscam.model.Signal;
import vn.thcbot.config.AntiScamConfig;
import vn.thcbot.config.GuildSettings;

import java.time.Instant;
import java.util.Optional;

/**
 * Rule detecting rapid duplicate flooding in the same channel.
 */
public final class RapidDuplicateRule implements DetectionRule {
    public static final String ID = "rapid-duplicate";

    private final AntiScamConfig config;

    public RapidDuplicateRule(AntiScamConfig config) {
        this.config = config;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Optional<Signal> evaluate(MessageSnapshot msg, GuildSettings settings) {
        if (msg.fingerprint() == null || msg.fingerprint().isEmpty()) {
            return Optional.empty();
        }
        Instant cutoff = msg.messageTimestamp().minus(config.duplicate().sameChannelWindow());
        int count = 0;
        for (FingerprintEvent event : msg.recentUserEvents()) {
            if (!event.timestamp().isBefore(cutoff)
                    && event.channelId() == msg.channelId()
                    && event.fingerprint().equals(msg.fingerprint())) {
                count++;
            }
        }
        int threshold = config.duplicate().sameChannelCount();
        if (count >= threshold) {
            return Optional.of(new Signal(
                    ID,
                    40,
                    "Lặp lại cùng nội dung " + count + " lần trong kênh trong "
                            + config.duplicate().sameChannelWindow().toSeconds() + "s",
                    false
            ));
        }
        return Optional.empty();
    }
}
