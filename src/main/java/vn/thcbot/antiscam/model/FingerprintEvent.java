package vn.thcbot.antiscam.model;

import java.time.Instant;

/**
 * Lightweight cached fingerprint event used for cross-channel / rapid duplicate detection and purge.
 */
public record FingerprintEvent(
        String fingerprint,
        long channelId,
        long messageId,
        Instant timestamp
) {
}
