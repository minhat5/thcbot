package vn.thcbot.antiscam;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import vn.thcbot.antiscam.domain.DomainBlocklist;
import vn.thcbot.antiscam.domain.UrlExtractor;
import vn.thcbot.antiscam.model.AttachmentInfo;
import vn.thcbot.antiscam.model.ExtractedUrl;
import vn.thcbot.antiscam.model.FingerprintEvent;
import vn.thcbot.antiscam.model.MessageSnapshot;
import vn.thcbot.antiscam.model.Severity;
import vn.thcbot.antiscam.model.Verdict;
import vn.thcbot.antiscam.rule.MessageFingerprintTracker;
import vn.thcbot.config.AntiScamConfig;
import vn.thcbot.config.ConfigLoader;
import vn.thcbot.config.GuildSettings;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class AntiScamRulesTest {

    private final AntiScamConfig config = ConfigLoader.load(
            null,
            Path.of("config/application.yml"),
            Map.of("DISCORD_TOKEN", "dummy-token")
    ).antiscam();

    private final MessageFingerprintTracker tracker = new MessageFingerprintTracker();

    static Stream<Arguments> sampleFixtures() throws IOException {
        try (var is = AntiScamRulesTest.class.getResourceAsStream("/scam-samples/samples.txt")) {
            assertThat(is).isNotNull();
            String content = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            List<Arguments> rows = new ArrayList<>();
            for (String line : content.split("\\R")) {
                String t = line.trim();
                if (!t.isEmpty() && !t.startsWith("#")) {
                    String[] parts = t.split("\\|", 2);
                    rows.add(Arguments.of(Severity.valueOf(parts[0]), parts[1]));
                }
            }
            return rows.stream();
        }
    }

    @ParameterizedTest
    @MethodSource("sampleFixtures")
    void evaluatesSampleFixturesToExpectedMinimumSeverity(Severity expectedMin, String text, @TempDir Path tmpDir) {
        try (DomainBlocklist blocklist = new DomainBlocklist(tmpDir, List.of(), Duration.ofHours(6), m -> {})) {
            AntiScamService svc = new AntiScamService(config, blocklist);
            MessageSnapshot snap = buildSnapshot(text, false, false, false, false, List.of(), List.of());
            Verdict verdict = svc.evaluate(snap, GuildSettings.defaults(1L));
            assertThat(verdict.severity().ordinal())
                    .as("Expected at least %s for: %s (got %s, score=%d, signals=%s)",
                            expectedMin, text, verdict.severity(), verdict.totalScore(), verdict.signals())
                    .isGreaterThanOrEqualTo(expectedMin.ordinal());
            if (expectedMin == Severity.CLEAN) {
                assertThat(verdict.severity()).isEqualTo(Severity.CLEAN);
            }
        }
    }

    @Test
    void freeNitroLookalikeAndEveryoneIsScam(@TempDir Path tmpDir) {
        try (DomainBlocklist bl = new DomainBlocklist(tmpDir, List.of(), Duration.ofHours(6), m -> {})) {
            AntiScamService svc = new AntiScamService(config, bl);
            MessageSnapshot snap = buildSnapshot(
                    "free nitro https://discorcl-gift.com/xyz @everyone",
                    false, true, false, false, List.of(), List.of());
            Verdict v = svc.evaluate(snap, GuildSettings.defaults(1L));
            assertThat(v.severity()).isEqualTo(Severity.SCAM);
        }
    }

    @Test
    void sameMessageAcross4ChannelsIn10SecondsIsScam(@TempDir Path tmpDir) {
        try (DomainBlocklist bl = new DomainBlocklist(tmpDir, List.of(), Duration.ofHours(6), m -> {})) {
            AntiScamService svc = new AntiScamService(config, bl);
            String text = "check this out https://unknown-promo.xyz/win";
            String norm = UrlExtractor.normalizeText(text);
            List<ExtractedUrl> urls = UrlExtractor.extract(text);
            String fp = tracker.computeFingerprint(norm, urls, List.of());
            Instant now = Instant.now();

            List<FingerprintEvent> events = List.of(
                    new FingerprintEvent(fp, 101L, 1L, now.minusSeconds(9)),
                    new FingerprintEvent(fp, 102L, 2L, now.minusSeconds(6)),
                    new FingerprintEvent(fp, 103L, 3L, now.minusSeconds(3)),
                    new FingerprintEvent(fp, 104L, 4L, now)
            );
            MessageSnapshot snap = buildSnapshot(text, false, true, false, false, List.of(), events);
            Verdict v = svc.evaluate(snap, GuildSettings.defaults(1L));
            assertThat(v.severity()).isEqualTo(Severity.SCAM);
        }
    }

    @Test
    void maskedMarkdownLinkIsAtLeastLikelyScam(@TempDir Path tmpDir) {
        try (DomainBlocklist bl = new DomainBlocklist(tmpDir, List.of(), Duration.ofHours(6), m -> {})) {
            AntiScamService svc = new AntiScamService(config, bl);
            MessageSnapshot snap = buildSnapshot(
                    "[discord.com/gifts](https://dlscord.gg/a)",
                    false, false, false, false, List.of(), List.of());
            Verdict v = svc.evaluate(snap, GuildSettings.defaults(1L));
            assertThat(v.severity().ordinal()).isGreaterThanOrEqualTo(Severity.LIKELY_SCAM.ordinal());
        }
    }

    @Test
    void youtubeLinkIsClean(@TempDir Path tmpDir) {
        try (DomainBlocklist bl = new DomainBlocklist(tmpDir, List.of(), Duration.ofHours(6), m -> {})) {
            AntiScamService svc = new AntiScamService(config, bl);
            MessageSnapshot snap = buildSnapshot(
                    "xem video này https://youtube.com/watch?v=dQw4w9WgXcQ",
                    false, false, false, false, List.of(), List.of());
            Verdict v = svc.evaluate(snap, GuildSettings.defaults(1L));
            assertThat(v.severity()).isEqualTo(Severity.CLEAN);
        }
    }

    @Test
    void adminSendingAnyLinkIsExempt(@TempDir Path tmpDir) {
        try (DomainBlocklist bl = new DomainBlocklist(tmpDir, List.of(), Duration.ofHours(6), m -> {})) {
            bl.addGlobalDomain("evil-scam.ru");
            AntiScamService svc = new AntiScamService(config, bl);
            MessageSnapshot snap = buildSnapshot(
                    "free nitro https://evil-scam.ru/test @everyone",
                    true, true, false, false, List.of(), List.of());
            Verdict v = svc.evaluate(snap, GuildSettings.defaults(1L));
            assertThat(v.severity()).isEqualTo(Severity.CLEAN);
        }
    }

    @Test
    void punycodeHomoglyphSpoofingOfficialDomainIsFlagged(@TempDir Path tmpDir) {
        try (DomainBlocklist bl = new DomainBlocklist(tmpDir, List.of(), Duration.ofHours(6), m -> {})) {
            AntiScamService svc = new AntiScamService(config, bl);
            // Cyrillic 'о' -> xn--discrd-61a.com or xn--discrd-c1a.com (with IDN unicode normalizing to discоrd -> discord)
            // Also test xn--dscord-...
            MessageSnapshot snap = buildSnapshot(
                    "claim gift https://xn--discrd-61a.com/free",
                    false, false, false, false, List.of(), List.of());
            Verdict v = svc.evaluate(snap, GuildSettings.defaults(1L));
            assertThat(v.severity().ordinal()).isGreaterThanOrEqualTo(Severity.LIKELY_SCAM.ordinal());
        }
    }

    @Test
    void editedMessageWithBlocklistDomainIsScam(@TempDir Path tmpDir) throws IOException {
        Files.writeString(tmpDir.resolve("feed.txt"), "evil-phish.xyz\n", StandardCharsets.UTF_8);
        try (DomainBlocklist bl = new DomainBlocklist(tmpDir, List.of(), Duration.ofHours(6), m -> {})) {
            AntiScamService svc = new AntiScamService(config, bl);
            MessageSnapshot editedSnap = buildSnapshot(
                    "check https://evil-phish.xyz/login",
                    false, false, false, true, List.of(), List.of());
            Verdict v = svc.evaluate(editedSnap, GuildSettings.defaults(1L));
            assertThat(v.severity()).isEqualTo(Severity.SCAM);
        }
    }

    @Test
    void inviteLinkFromOldAccountDoesNotDelete(@TempDir Path tmpDir) {
        try (DomainBlocklist bl = new DomainBlocklist(tmpDir, List.of(), Duration.ofHours(6), m -> {})) {
            AntiScamService svc = new AntiScamService(config, bl);
            MessageSnapshot snap = buildSnapshot(
                    "discord.gg/abc123",
                    false, false, false, false, List.of(), List.of());
            Verdict v = svc.evaluate(snap, GuildSettings.defaults(1L));
            assertThat(v.severity()).isEqualTo(Severity.CLEAN);
        }
    }

    @Test
    void allowedDomainOverridesBlocklist(@TempDir Path tmpDir) throws IOException {
        Files.writeString(tmpDir.resolve("feed.txt"), "youtube.com\ntrusted-partner.org\n", StandardCharsets.UTF_8);
        try (DomainBlocklist bl = new DomainBlocklist(tmpDir, List.of(), Duration.ofHours(6), m -> {})) {
            AntiScamService svc = new AntiScamService(config, bl);
            GuildSettings settings = new GuildSettings(
                    1L, java.util.OptionalLong.empty(), java.util.OptionalInt.empty(), java.util.OptionalLong.empty(),
                    java.util.Optional.empty(), java.util.OptionalLong.empty(), java.util.OptionalLong.empty(), false,
                    java.util.OptionalInt.empty(), java.util.OptionalInt.empty(), java.util.OptionalInt.empty(),
                    java.util.Optional.empty(), java.util.Optional.empty(),
                    Set.of(), Set.of(), Set.of("trusted-partner.org"), Set.of());
            MessageSnapshot snap = buildSnapshot(
                    "link https://trusted-partner.org/info",
                    false, false, false, false, List.of(), List.of());
            Verdict v = svc.evaluate(snap, settings);
            assertThat(v.severity()).isEqualTo(Severity.CLEAN);
        }
    }

    @Test
    void newAccountOnlyAddsScoreWhenAnotherSignalTriggersAndStrictModeLowersThreshold(@TempDir Path tmpDir) {
        try (DomainBlocklist bl = new DomainBlocklist(tmpDir, List.of(), Duration.ofHours(6), m -> {})) {
            AntiScamService svc = new AntiScamService(config, bl);
            Instant now = Instant.now();

            // Benign text from brand new account -> CLEAN
            MessageSnapshot cleanNewAcc = new MessageSnapshot(
                    1L, 10L, 100L, 200L, false, false, false,
                    now.minus(Duration.ofHours(2)), now.minus(Duration.ofMinutes(5)), now,
                    "xin chào mọi người", "xin chào mọi người", Set.of(), List.of(),
                    0, false, List.of(), "fp1", List.of(), true, false);
            assertThat(svc.evaluate(cleanNewAcc, GuildSettings.defaults(1L)).severity()).isEqualTo(Severity.CLEAN);

            // Invite link (25) + new account (15) + first message link (15) = 55 -> SUSPICIOUS normally,
            // but LIKELY_SCAM (>= 45) when strict-mode=true
            String invite = "discord.gg/abc123 https://promo-example.xyz";
            MessageSnapshot riskyNewAcc = new MessageSnapshot(
                    1L, 10L, 101L, 200L, false, false, false,
                    now.minus(Duration.ofHours(2)), now.minus(Duration.ofMinutes(5)), now,
                    invite, UrlExtractor.normalizeText(invite), Set.of(), UrlExtractor.extract(invite),
                    0, false, List.of(), "fp2", List.of(), true, false);

            Verdict normal = svc.evaluate(riskyNewAcc, GuildSettings.defaults(1L));
            assertThat(normal.totalScore()).isEqualTo(55);
            assertThat(normal.severity()).isEqualTo(Severity.SUSPICIOUS);

            GuildSettings strictSettings = new GuildSettings(
                    1L, java.util.OptionalLong.empty(), java.util.OptionalInt.empty(), java.util.OptionalLong.empty(),
                    java.util.Optional.empty(), java.util.OptionalLong.empty(), java.util.OptionalLong.empty(), true,
                    java.util.OptionalInt.empty(), java.util.OptionalInt.empty(), java.util.OptionalInt.empty(),
                    java.util.Optional.empty(), java.util.Optional.empty(),
                    Set.of(), Set.of(), Set.of(), Set.of());
            Verdict strict = svc.evaluate(riskyNewAcc, strictSettings);
            assertThat(strict.severity()).isEqualTo(Severity.LIKELY_SCAM);
        }
    }

    @Test
    void qrImageWithScanKeywordTriggersRule(@TempDir Path tmpDir) {
        try (DomainBlocklist bl = new DomainBlocklist(tmpDir, List.of(), Duration.ofHours(6), m -> {})) {
            AntiScamService svc = new AntiScamService(config, bl);
            MessageSnapshot snap = buildSnapshot(
                    "Scan QR to verify and claim your reward",
                    false, false, false, false,
                    List.of(new AttachmentInfo("qr.png", 12345, true)),
                    List.of());
            Verdict v = svc.evaluate(snap, GuildSettings.defaults(1L));
            assertThat(v.severity()).isEqualTo(Severity.SUSPICIOUS);
            assertThat(v.signals()).extracting(s -> s.ruleId()).contains("qr-image");
        }
    }

    private MessageSnapshot buildSnapshot(
            String raw,
            boolean isAdmin,
            boolean mentionsEveryone,
            boolean firstMessage,
            boolean edited,
            List<AttachmentInfo> attachments,
            List<FingerprintEvent> recentEvents
    ) {
        String norm = UrlExtractor.normalizeText(raw);
        List<ExtractedUrl> urls = UrlExtractor.extract(raw);
        String fp = tracker.computeFingerprint(norm, urls, attachments);
        Instant now = Instant.now();
        return new MessageSnapshot(
                1L, 104L, 999L, 500L,
                false, false, isAdmin,
                now.minus(Duration.ofDays(365)),
                now.minus(Duration.ofDays(30)),
                now,
                raw, norm, Set.of(), urls,
                0, mentionsEveryone, attachments, fp, recentEvents, firstMessage, edited
        );
    }
}
