package vn.thcbot.antiscam.action;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.requests.ErrorResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.thcbot.antiscam.model.ExtractedUrl;
import vn.thcbot.antiscam.model.FingerprintEvent;
import vn.thcbot.antiscam.model.MessageSnapshot;
import vn.thcbot.antiscam.model.Severity;
import vn.thcbot.antiscam.model.Signal;
import vn.thcbot.antiscam.model.Verdict;
import vn.thcbot.common.Messages;
import vn.thcbot.common.TimeFormat;
import vn.thcbot.config.AntiScamConfig;
import vn.thcbot.config.GuildSettings;
import vn.thcbot.persistence.ModerationLogRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Executes anti-scam punishments in strict order (delete -> timeout -> purge -> DM -> mod-log),
 * enforcing 60s idempotency per user so burst spam across channels does not spam timeouts or logs.
 */
public final class ActionExecutor {
    private static final Logger log = LoggerFactory.getLogger(ActionExecutor.class);

    private final AntiScamConfig config;
    private final ModLogPublisher logPublisher;
    private final ModerationLogRepository logRepo;
    private final Messages messages;
    private final Cache<String, Boolean> punishmentCooldown;

    public ActionExecutor(
            AntiScamConfig config,
            ModLogPublisher logPublisher,
            ModerationLogRepository logRepo,
            Messages messages
    ) {
        this.config = config;
        this.logPublisher = logPublisher;
        this.logRepo = logRepo;
        this.messages = messages;
        this.punishmentCooldown = Caffeine.newBuilder()
                .expireAfterWrite(60, TimeUnit.SECONDS)
                .maximumSize(50_000)
                .build();
    }

    public void execute(
            Message message,
            Member target,
            GuildSettings settings,
            MessageSnapshot snapshot,
            Verdict verdict
    ) {
        if (!verdict.requiresAction()) {
            return;
        }
        Guild guild = message.getGuild();
        Member self = guild.getSelfMember();
        GuildMessageChannel channel = message.getGuildChannel();

        if (verdict.severity() == Severity.SUSPICIOUS) {
            String summary = messages.get("antiscam.action.none");
            logPublisher.publish(guild, settings, snapshot, verdict, summary, false);
            recordDbLog(snapshot, verdict, summary);
            return;
        }

        // Step 1: Delete the offending message first whenever possible
        boolean canDeleteHere = self.hasPermission(channel, Permission.MESSAGE_MANAGE);
        if (canDeleteHere) {
            message.delete().reason("Anti-Scam: " + verdict.severity().name()).queue(
                    null,
                    err -> handleRestFailure("xóa tin nhắn", err)
            );
        }

        // Step 2: Idempotency check (at most 1 timeout + DM + mod-log per user within 60s)
        String lockKey = guild.getIdLong() + ":" + target.getIdLong();
        boolean firstInWindow = punishmentCooldown.asMap().putIfAbsent(lockKey, Boolean.TRUE) == null;
        if (!firstInWindow) {
            if (verdict.severity() == Severity.SCAM && canDeleteHere) {
                // Keep deleting burst messages silently
                purgeCachedMessages(guild, snapshot, self);
            }
            return;
        }

        Duration timeoutDuration = verdict.severity() == Severity.SCAM
                ? settings.effectiveTimeoutScam(config)
                : settings.effectiveTimeoutLikelyScam(config);

        boolean canTimeout = self.hasPermission(Permission.MODERATE_MEMBERS) && self.canInteract(target);
        boolean missingPerms = !canDeleteHere || !canTimeout;

        if (canTimeout) {
            target.timeoutFor(timeoutDuration)
                    .reason("Anti-Scam: " + verdict.severity().name() + " (score=" + verdict.totalScore() + ")")
                    .queue(null, err -> handleRestFailure("timeout thành viên", err));
        }

        int purgedCount = 0;
        if (verdict.severity() == Severity.SCAM) {
            purgedCount = purgeCachedMessages(guild, snapshot, self);
            // Send DM warning (silently ignore closed DMs)
            String dmText = messages.get("antiscam.dm.warning", guild.getName(), TimeFormat.formatHuman(timeoutDuration));
            target.getUser().openPrivateChannel().queue(
                    pc -> pc.sendMessage(dmText).queue(null, err -> {}),
                    err -> {}
            );
        }

        String summary = verdict.severity() == Severity.SCAM
                ? messages.get("antiscam.action.scam", purgedCount + 1, TimeFormat.formatHuman(timeoutDuration))
                : messages.get("antiscam.action.likely", TimeFormat.formatHuman(timeoutDuration));

        log.info("Anti-Scam xử lý user {} trong guild {}: severity={}, score={}, rules={}",
                target.getIdLong(), guild.getIdLong(), verdict.severity(), verdict.totalScore(),
                verdict.signals().stream().map(Signal::ruleId).collect(Collectors.joining(",")));

        logPublisher.publish(guild, settings, snapshot, verdict, summary, missingPerms);
        recordDbLog(snapshot, verdict, summary);
    }

    private int purgeCachedMessages(Guild guild, MessageSnapshot snapshot, Member self) {
        Instant cutoff = snapshot.messageTimestamp().minus(config.purgeWindow());
        Map<Long, List<String>> byChannel = new HashMap<>();
        for (FingerprintEvent ev : snapshot.recentUserEvents()) {
            if (ev.messageId() == snapshot.messageId() || ev.timestamp().isBefore(cutoff)) {
                continue;
            }
            byChannel.computeIfAbsent(ev.channelId(), k -> new ArrayList<>())
                    .add(Long.toUnsignedString(ev.messageId()));
        }

        int totalQueued = 0;
        for (Map.Entry<Long, List<String>> entry : byChannel.entrySet()) {
            GuildMessageChannel ch = guild.getChannelById(GuildMessageChannel.class, entry.getKey());
            if (ch == null || !self.hasPermission(ch, Permission.MESSAGE_MANAGE)) {
                continue;
            }
            List<String> ids = entry.getValue();
            totalQueued += ids.size();
            if (ids.size() == 1) {
                ch.deleteMessageById(ids.getFirst()).queue(null, err -> handleRestFailure("purge 1 tin", err));
            } else {
                // Discord bulk delete accepts 2..100 messages
                for (int i = 0; i < ids.size(); i += 100) {
                    List<String> batch = ids.subList(i, Math.min(i + 100, ids.size()));
                    if (batch.size() == 1) {
                        ch.deleteMessageById(batch.getFirst()).queue(null, err -> {});
                    } else {
                        ch.deleteMessagesByIds(batch).queue(null, err -> handleRestFailure("purge hàng loạt", err));
                    }
                }
            }
        }
        return totalQueued;
    }

    private void recordDbLog(MessageSnapshot snapshot, Verdict verdict, String summary) {
        try {
            String rules = verdict.signals().stream().map(Signal::ruleId).collect(Collectors.joining(","));
            String domains = snapshot.urls().stream()
                    .map(ExtractedUrl::normalizedDomain)
                    .distinct()
                    .collect(Collectors.joining(","));
            String snippet = ModLogPublisher.buildDefangedSnippet(snapshot.rawContent());
            logRepo.insert(new ModerationLogRepository.Entry(
                    snapshot.guildId(),
                    snapshot.authorId(),
                    snapshot.channelId(),
                    rules,
                    verdict.totalScore(),
                    verdict.severity().name(),
                    summary,
                    domains,
                    snippet,
                    snapshot.messageTimestamp()
            ));
        } catch (Exception e) {
            log.warn("Không ghi được moderation_log vào SQLite: {}", e.getMessage());
        }
    }

    private void handleRestFailure(String op, Throwable err) {
        if (err instanceof ErrorResponseException ere) {
            if (ere.getErrorResponse() == ErrorResponse.UNKNOWN_MESSAGE) {
                return;
            }
            if (ere.getErrorResponse() == ErrorResponse.MISSING_PERMISSIONS) {
                log.warn("Thiếu quyền Discord khi {}: {}", op, ere.getMessage());
                return;
            }
        }
        log.warn("Lỗi Discord REST khi {}: {}", op, err.getMessage());
    }
}
