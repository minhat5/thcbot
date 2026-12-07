package vn.thcbot.antiscam.model;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Immutable JDA-free snapshot of a message passed into pure {@code DetectionRule} implementations.
 */
public record MessageSnapshot(
        long guildId,
        long channelId,
        long messageId,
        long authorId,
        boolean isBot,
        boolean isWebhook,
        boolean isAdminOrMod,
        Instant accountCreatedAt,
        Instant memberJoinedAt,
        Instant messageTimestamp,
        String rawContent,
        String normalizedText,
        Set<Long> roleIds,
        List<ExtractedUrl> urls,
        int userAndRoleMentionCount,
        boolean mentionsEveryoneWithoutPermission,
        List<AttachmentInfo> attachments,
        String fingerprint,
        List<FingerprintEvent> recentUserEvents,
        boolean firstMessageInGuild,
        boolean edited
) {
}
