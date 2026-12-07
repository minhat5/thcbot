package vn.thcbot.antiscam.rule;

import vn.thcbot.antiscam.model.FingerprintEvent;
import vn.thcbot.antiscam.model.MessageSnapshot;
import vn.thcbot.antiscam.model.Signal;
import vn.thcbot.config.AntiScamConfig;
import vn.thcbot.config.GuildSettings;

import java.time.Instant;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

/**
 * Rule detecting compromised accounts blasting identical spam across multiple channels.
 */
public final class CrossChannelDuplicateRule implements DetectionRule {
    public static final String ID = "cross-channel-duplicate";

    private final AntiScamConfig config;

    public CrossChannelDuplicateRule(AntiScamConfig config) {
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
        Instant cutoff = msg.messageTimestamp().minus(config.duplicate().crossChannelWindow());
        Set<Long> distinctChannels = new HashSet<>();
        for (FingerprintEvent event : msg.recentUserEvents()) {
            if (!event.timestamp().isBefore(cutoff) && event.fingerprint().equals(msg.fingerprint())) {
                distinctChannels.add(event.channelId());
            }
        }
        int threshold = config.duplicate().crossChannelCount();
        if (distinctChannels.size() >= threshold) {
            return Optional.of(new Signal(
                    ID,
                    80,
                    "Gửi cùng nội dung vào " + distinctChannels.size() + " kênh trong "
                            + config.duplicate().crossChannelWindow().toSeconds() + "s",
                    false
            ));
        }
        return Optional.empty();
    }
}
