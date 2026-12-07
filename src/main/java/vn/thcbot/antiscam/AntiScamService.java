package vn.thcbot.antiscam;

import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.thcbot.antiscam.action.ActionExecutor;
import vn.thcbot.antiscam.domain.DomainBlocklist;
import vn.thcbot.antiscam.domain.UrlExtractor;
import vn.thcbot.antiscam.model.AttachmentInfo;
import vn.thcbot.antiscam.model.ExtractedUrl;
import vn.thcbot.antiscam.model.FingerprintEvent;
import vn.thcbot.antiscam.model.MessageSnapshot;
import vn.thcbot.antiscam.model.Severity;
import vn.thcbot.antiscam.model.Signal;
import vn.thcbot.antiscam.model.Verdict;
import vn.thcbot.antiscam.rule.BlocklistDomainRule;
import vn.thcbot.antiscam.rule.CrossChannelDuplicateRule;
import vn.thcbot.antiscam.rule.DetectionRule;
import vn.thcbot.antiscam.rule.FirstMessageLinkRule;
import vn.thcbot.antiscam.rule.InviteLinkRule;
import vn.thcbot.antiscam.rule.LookalikeDomainRule;
import vn.thcbot.antiscam.rule.MassMentionRule;
import vn.thcbot.antiscam.rule.MessageFingerprintTracker;
import vn.thcbot.antiscam.rule.NewAccountRule;
import vn.thcbot.antiscam.rule.QrImageRule;
import vn.thcbot.antiscam.rule.RapidDuplicateRule;
import vn.thcbot.antiscam.rule.ScamKeywordRule;
import vn.thcbot.config.AntiScamConfig;
import vn.thcbot.config.GuildSettings;
import vn.thcbot.persistence.GuildSettingsRepository;
import vn.thcbot.persistence.ModerationLogRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Coordinates anti-scam evaluation off the JDA gateway thread, runs pure rules, computes verdicts,
 * dispatches enforcement actions, and prunes expired moderation logs.
 */
public final class AntiScamService implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(AntiScamService.class);

    private final AntiScamConfig config;
    private final GuildSettingsRepository settingsRepo;
    private final ModerationLogRepository logRepo;
    private final MessageFingerprintTracker tracker;
    private final ActionExecutor actionExecutor;
    private final List<DetectionRule> rules;
    private final ExecutorService workerExecutor;
    private final ScheduledExecutorService cleanupScheduler;

    public AntiScamService(
            AntiScamConfig config,
            GuildSettingsRepository settingsRepo,
            ModerationLogRepository logRepo,
            DomainBlocklist blocklist,
            MessageFingerprintTracker tracker,
            ActionExecutor actionExecutor
    ) {
        this.config = config;
        this.settingsRepo = settingsRepo;
        this.logRepo = logRepo;
        this.tracker = tracker;
        this.actionExecutor = actionExecutor;
        this.rules = createDefaultRules(config, blocklist);
        this.workerExecutor = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "antiscam-worker");
            t.setDaemon(true);
            return t;
        });
        this.cleanupScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "antiscam-log-pruner");
            t.setDaemon(true);
            return t;
        });
        this.cleanupScheduler.scheduleAtFixedRate(this::pruneExpiredLogs, 1, 24, TimeUnit.HOURS);
    }

    /**
     * Convenience constructor for pure unit testing without JDA / executor overhead.
     */
    public AntiScamService(AntiScamConfig config, DomainBlocklist blocklist) {
        this.config = config;
        this.settingsRepo = null;
        this.logRepo = null;
        this.tracker = new MessageFingerprintTracker();
        this.actionExecutor = null;
        this.rules = createDefaultRules(config, blocklist);
        this.workerExecutor = null;
        this.cleanupScheduler = null;
    }

    public static List<DetectionRule> createDefaultRules(AntiScamConfig config, DomainBlocklist blocklist) {
        return List.of(
                new BlocklistDomainRule(blocklist, config),
                new LookalikeDomainRule(config),
                new vn.thcbot.antiscam.rule.MaskedLinkRule(),
                new CrossChannelDuplicateRule(config),
                new RapidDuplicateRule(config),
                new MassMentionRule(config),
                new ScamKeywordRule(config),
                new InviteLinkRule(),
                new NewAccountRule(config),
                new FirstMessageLinkRule(config),
                new QrImageRule()
        );
    }

    public void handleMessage(Message message, boolean edited) {
        if (!message.isFromGuild() || message.getAuthor().isBot() || message.isWebhookMessage()) {
            return;
        }
        Member member = message.getMember();
        if (member == null) {
            return;
        }
        workerExecutor.execute(() -> processOnWorker(message, member, edited));
    }

    private void processOnWorker(Message message, Member member, boolean edited) {
        try {
            long guildId = message.getGuild().getIdLong();
            GuildSettings settings = settingsRepo.get(guildId);
            if (!settings.isAntiscamEnabled(config)) {
                return;
            }
            if (isExempt(message, member, settings)) {
                return;
            }

            MessageSnapshot snapshot = toSnapshot(message, member, edited);
            if (tracker.isFingerprintIgnored(guildId, snapshot.fingerprint())) {
                return;
            }

            Verdict verdict = evaluate(snapshot, settings);
            if (verdict.requiresAction()) {
                actionExecutor.execute(message, member, settings, snapshot, verdict);
            }
        } catch (Exception e) {
            log.error("Lỗi xử lý anti-scam cho message {}: {}", message.getIdLong(), e.getMessage(), e);
        }
    }

    /**
     * Pure scoring function usable directly in unit tests and {@code /antiscam test}.
     */
    public Verdict evaluate(MessageSnapshot snapshot, GuildSettings settings) {
        if (snapshot.isBot() || snapshot.isWebhook() || snapshot.isAdminOrMod()) {
            return new Verdict(Severity.CLEAN, 0, List.of());
        }
        if (settings.ignoredChannelIds().contains(snapshot.channelId())) {
            return new Verdict(Severity.CLEAN, 0, List.of());
        }
        for (Long roleId : snapshot.roleIds()) {
            if (settings.whitelistRoleIds().contains(roleId)) {
                return new Verdict(Severity.CLEAN, 0, List.of());
            }
        }

        List<Signal> primarySignals = new ArrayList<>();
        List<Signal> dependentSignals = new ArrayList<>();
        boolean hardBlock = false;

        for (DetectionRule rule : rules) {
            long startNs = System.nanoTime();
            Optional<Signal> sigOpt = rule.evaluate(snapshot, settings);
            long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
            if (elapsedMs > 20) {
                log.warn("Rule {} chạy chậm: {}ms", rule.id(), elapsedMs);
            }
            if (sigOpt.isPresent()) {
                Signal sig = sigOpt.get();
                if (rule.requiresOtherSignal()) {
                    dependentSignals.add(sig);
                } else {
                    primarySignals.add(sig);
                    if (sig.hardBlock()) {
                        hardBlock = true;
                    }
                }
            }
        }

        if (primarySignals.isEmpty()) {
            return new Verdict(Severity.CLEAN, 0, List.of());
        }

        List<Signal> allSignals = new ArrayList<>(primarySignals.size() + dependentSignals.size());
        allSignals.addAll(primarySignals);
        allSignals.addAll(dependentSignals);

        int totalScore = allSignals.stream().mapToInt(Signal::score).sum();
        if (hardBlock) {
            totalScore = Math.max(totalScore, 100);
        }

        Severity severity = resolveSeverity(totalScore, settings);
        return new Verdict(severity, totalScore, List.copyOf(allSignals));
    }

    /**
     * Builds a dry-run {@link MessageSnapshot} for {@code /antiscam test}.
     */
    public MessageSnapshot buildDryRunSnapshot(long guildId, long userId, String text) {
        String normalized = UrlExtractor.normalizeText(text);
        List<ExtractedUrl> urls = UrlExtractor.extract(text);
        String fp = tracker.computeFingerprint(normalized, urls, List.of());
        Instant now = Instant.now();
        return new MessageSnapshot(
                guildId,
                0L,
                0L,
                userId,
                false,
                false,
                false,
                now.minusSeconds(86400 * 30L),
                now.minusSeconds(86400 * 7L),
                now,
                text,
                normalized,
                Set.of(),
                urls,
                0,
                text.contains("@everyone") || text.contains("@here"),
                List.of(),
                fp,
                List.of(),
                false,
                false
        );
    }

    private MessageSnapshot toSnapshot(Message message, Member member, boolean edited) {
        StringBuilder combined = new StringBuilder(message.getContentRaw());
        for (MessageEmbed embed : message.getEmbeds()) {
            if (embed.getTitle() != null) {
                combined.append(' ').append(embed.getTitle());
            }
            if (embed.getDescription() != null) {
                combined.append(' ').append(embed.getDescription());
            }
        }
        List<AttachmentInfo> attachments = message.getAttachments().stream()
                .map(att -> new AttachmentInfo(att.getFileName(), att.getSize(), att.isImage()))
                .toList();
        for (AttachmentInfo att : attachments) {
            combined.append(' ').append(att.fileName());
        }

        String rawCombined = combined.toString();
        String normalized = UrlExtractor.normalizeText(rawCombined);
        List<ExtractedUrl> urls = UrlExtractor.extract(rawCombined);
        String fp = tracker.computeFingerprint(normalized, urls, attachments);

        Instant now = Instant.now();
        long guildId = message.getGuild().getIdLong();
        long authorId = member.getIdLong();
        List<FingerprintEvent> recent = tracker.recordAndSnapshot(
                guildId, authorId, message.getChannel().getIdLong(), message.getIdLong(), fp, now);
        boolean firstMsg = !edited && tracker.markAndCheckFirstMessage(guildId, authorId);

        int mentionCount = message.getMentions().getUsers().size() + message.getMentions().getRoles().size();
        boolean mentionsEveryone = message.getMentions().mentionsEveryone()
                && !member.hasPermission(message.getGuildChannel(), Permission.MESSAGE_MENTION_EVERYONE);

        Set<Long> roleIds = member.getRoles().stream().map(Role::getIdLong).collect(Collectors.toSet());
        Instant joinedAt = member.hasTimeJoined() ? member.getTimeJoined().toInstant() : null;

        return new MessageSnapshot(
                guildId,
                message.getChannel().getIdLong(),
                message.getIdLong(),
                authorId,
                false,
                false,
                hasModBypassPermission(member),
                member.getUser().getTimeCreated().toInstant(),
                joinedAt,
                now,
                message.getContentRaw(),
                normalized,
                roleIds,
                urls,
                mentionCount,
                mentionsEveryone,
                attachments,
                fp,
                recent,
                firstMsg,
                edited
        );
    }

    private boolean isExempt(Message message, Member member, GuildSettings settings) {
        if (hasModBypassPermission(member)) {
            return true;
        }
        if (settings.ignoredChannelIds().contains(message.getChannel().getIdLong())) {
            return true;
        }
        for (Role role : member.getRoles()) {
            if (settings.whitelistRoleIds().contains(role.getIdLong())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasModBypassPermission(Member member) {
        return member.hasPermission(Permission.ADMINISTRATOR)
                || member.hasPermission(Permission.MESSAGE_MANAGE)
                || member.hasPermission(Permission.MANAGE_SERVER);
    }

    private Severity resolveSeverity(int totalScore, GuildSettings settings) {
        if (totalScore >= settings.effectiveScamThreshold(config)) {
            return Severity.SCAM;
        }
        if (totalScore >= settings.effectiveLikelyScamThreshold(config)) {
            return Severity.LIKELY_SCAM;
        }
        if (totalScore >= settings.effectiveSuspiciousThreshold(config)) {
            return Severity.SUSPICIOUS;
        }
        return Severity.CLEAN;
    }

    private void pruneExpiredLogs() {
        try {
            if (logRepo != null) {
                int deleted = logRepo.pruneOlderThan(Instant.now().minus(config.logRetention()));
                if (deleted > 0) {
                    log.info("Đã dọn {} dòng moderation_log quá hạn", deleted);
                }
            }
        } catch (Exception e) {
            log.warn("Lỗi dọn dẹp moderation_log: {}", e.getMessage());
        }
    }

    @Override
    public void close() {
        if (workerExecutor != null) {
            workerExecutor.shutdownNow();
        }
        if (cleanupScheduler != null) {
            cleanupScheduler.shutdownNow();
        }
    }
}
