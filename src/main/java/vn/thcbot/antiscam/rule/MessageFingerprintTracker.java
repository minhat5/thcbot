package vn.thcbot.antiscam.rule;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import vn.thcbot.antiscam.domain.UrlExtractor;
import vn.thcbot.antiscam.model.AttachmentInfo;
import vn.thcbot.antiscam.model.ExtractedUrl;
import vn.thcbot.antiscam.model.FingerprintEvent;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Tracks recent message fingerprints per guild/user in Caffeine memory (no raw message text stored)
 * for cross-channel duplicate detection, rapid-duplicate detection, 24h false-positive ignores, and purge.
 */
public final class MessageFingerprintTracker {
    private static final int MAX_EVENTS_PER_USER = 20;

    private final Cache<String, Deque<FingerprintEvent>> userEvents;
    private final Cache<String, Boolean> seenUsers;
    private final Cache<String, Boolean> ignoredFingerprints;

    public MessageFingerprintTracker() {
        this.userEvents = Caffeine.newBuilder()
                .expireAfterWrite(2, TimeUnit.MINUTES)
                .maximumSize(100_000)
                .build();
        this.seenUsers = Caffeine.newBuilder()
                .expireAfterAccess(7, TimeUnit.DAYS)
                .maximumSize(200_000)
                .build();
        this.ignoredFingerprints = Caffeine.newBuilder()
                .expireAfterWrite(24, TimeUnit.HOURS)
                .maximumSize(50_000)
                .build();
    }

    public String computeFingerprint(String normalizedText, List<ExtractedUrl> urls, List<AttachmentInfo> attachments) {
        String strippedText = normalizedText
                .replaceAll("<@!?\\d+>|<@&\\d+>|<#\\d+>", "")
                .replaceAll("\\d+", "")
                .replaceAll("\\s+", " ")
                .trim();

        StringBuilder material = new StringBuilder();
        if (strippedText.isEmpty() && urls.isEmpty() && !attachments.isEmpty()) {
            attachments.stream()
                    .map(a -> a.fileName() + ":" + a.sizeBytes())
                    .sorted()
                    .forEach(s -> material.append(s).append('|'));
        } else {
            material.append(strippedText).append('|');
            urls.stream()
                    .map(ExtractedUrl::normalizedDomain)
                    .distinct()
                    .sorted()
                    .forEach(d -> material.append(d).append(','));
        }
        return sha256Hex(material.toString());
    }

    /**
     * Records an event and returns the user's recent events (including the newly recorded event).
     */
    public List<FingerprintEvent> recordAndSnapshot(
            long guildId,
            long userId,
            long channelId,
            long messageId,
            String fingerprint,
            Instant timestamp
    ) {
        String key = userKey(guildId, userId);
        Deque<FingerprintEvent> deque = userEvents.get(key, k -> new ArrayDeque<>());
        FingerprintEvent event = new FingerprintEvent(fingerprint, channelId, messageId, timestamp);
        synchronized (deque) {
            // Avoid adding duplicate entry when evaluating an edit of the same messageId
            deque.removeIf(e -> e.messageId() == messageId);
            deque.addLast(event);
            while (deque.size() > MAX_EVENTS_PER_USER) {
                deque.removeFirst();
            }
            return List.copyOf(deque);
        }
    }

    public List<Long> getRecentMessageIds(long guildId, long userId, Duration window, Instant now) {
        Deque<FingerprintEvent> deque = userEvents.getIfPresent(userKey(guildId, userId));
        if (deque == null) {
            return List.of();
        }
        Instant cutoff = now.minus(window);
        List<Long> ids = new ArrayList<>();
        synchronized (deque) {
            for (FingerprintEvent e : deque) {
                if (!e.timestamp().isBefore(cutoff)) {
                    ids.add(e.messageId());
                }
            }
        }
        return ids;
    }

    public boolean markAndCheckFirstMessage(long guildId, long userId) {
        String key = userKey(guildId, userId);
        return seenUsers.asMap().putIfAbsent(key, Boolean.TRUE) == null;
    }

    public void ignoreFingerprint24h(long guildId, String fingerprint) {
        if (fingerprint != null && !fingerprint.isBlank()) {
            ignoredFingerprints.put(guildId + ":" + fingerprint, Boolean.TRUE);
        }
    }

    public boolean isFingerprintIgnored(long guildId, String fingerprint) {
        return fingerprint != null && ignoredFingerprints.getIfPresent(guildId + ":" + fingerprint) != null;
    }

    private static String userKey(long guildId, long userId) {
        return guildId + ":" + userId;
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
