package vn.thcbot.antiscam.action;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.components.MessageTopLevelComponent;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.UserSnowflake;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.requests.ErrorResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.thcbot.antiscam.domain.DomainBlocklist;
import vn.thcbot.antiscam.domain.UrlExtractor;
import vn.thcbot.antiscam.model.ExtractedUrl;
import vn.thcbot.antiscam.model.MessageSnapshot;
import vn.thcbot.antiscam.model.Severity;
import vn.thcbot.antiscam.model.Verdict;
import vn.thcbot.antiscam.rule.MessageFingerprintTracker;
import vn.thcbot.common.EmbedFactory;
import vn.thcbot.common.Messages;
import vn.thcbot.common.TimeFormat;
import vn.thcbot.config.GuildSettings;
import vn.thcbot.persistence.GuildSettingsRepository;

import java.awt.Color;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Publishes anti-scam moderation logs to a guild's configured mod-log channel and handles moderator action buttons,
 * including role-hierarchy validation, 2-step ban confirmation with button locking, and ban notifications.
 */
public final class ModLogPublisher {
    private static final Logger log = LoggerFactory.getLogger(ModLogPublisher.class);

    record PendingBan(
            String offerId,
            long guildId,
            long targetUserId,
            long modUserId,
            long logChannelId,
            long logMessageId
    ) {
    }

    private final GuildSettingsRepository settingsRepo;
    private final MessageFingerprintTracker tracker;
    private final DomainBlocklist blocklist;
    private final Messages messages;
    private final Cache<String, String> fingerprintByPrefix;
    private final Cache<String, PendingBan> pendingBans;

    public ModLogPublisher(
            GuildSettingsRepository settingsRepo,
            MessageFingerprintTracker tracker,
            DomainBlocklist blocklist,
            Messages messages
    ) {
        this.settingsRepo = settingsRepo;
        this.tracker = tracker;
        this.blocklist = blocklist;
        this.messages = messages;
        this.fingerprintByPrefix = Caffeine.newBuilder()
                .expireAfterWrite(24, TimeUnit.HOURS)
                .maximumSize(50_000)
                .build();
        this.pendingBans = Caffeine.newBuilder()
                .expireAfterWrite(60, TimeUnit.SECONDS)
                .maximumSize(5_000)
                .build();
    }

    public void publish(
            Guild guild,
            GuildSettings settings,
            MessageSnapshot snapshot,
            Verdict verdict,
            String actionSummary,
            boolean missingPermissions
    ) {
        if (settings.modLogChannelId().isEmpty()) {
            return;
        }
        TextChannel logChannel = guild.getTextChannelById(settings.modLogChannelId().getAsLong());
        if (logChannel == null || !logChannel.canTalk()) {
            return;
        }

        Color color = switch (verdict.severity()) {
            case SUSPICIOUS -> EmbedFactory.WARNING;
            case LIKELY_SCAM -> EmbedFactory.ORANGE;
            case SCAM -> EmbedFactory.ERROR;
            case CLEAN -> EmbedFactory.INFO;
        };

        String accountAge = snapshot.accountCreatedAt() != null
                ? TimeFormat.formatHuman(Duration.between(snapshot.accountCreatedAt(), snapshot.messageTimestamp()))
                : "Không rõ";
        String memberAge = snapshot.memberJoinedAt() != null
                ? TimeFormat.formatHuman(Duration.between(snapshot.memberJoinedAt(), snapshot.messageTimestamp()))
                : "Không rõ";

        String snippet = buildDefangedSnippet(snapshot.rawContent());
        String rulesText = verdict.signals().stream()
                .map(s -> "• `" + s.ruleId() + "` (+" + s.score() + "): " + s.reason())
                .collect(Collectors.joining("\n"));
        if (rulesText.length() > 1000) {
            rulesText = rulesText.substring(0, 997) + "...";
        }

        String actionField = missingPermissions
                ? actionSummary + "\n" + messages.get("antiscam.log.missing_perms")
                : actionSummary;

        EmbedBuilder eb = EmbedFactory.builder(color)
                .setTitle("🛡️ Anti-Scam: " + verdict.severity().name() + " (" + verdict.totalScore() + " điểm)")
                .addField("Thành viên", "<@" + snapshot.authorId() + "> (`" + snapshot.authorId() + "`)", true)
                .addField("Kênh", "<#" + snapshot.channelId() + ">", true)
                .addField("Tuổi TK / Vào server", accountAge + " / " + memberAge, true)
                .addField("Nội dung rút gọn", "```\n" + snippet + "\n```", false)
                .addField("Rule kích hoạt", rulesText.isEmpty() ? "Không có" : rulesText, false)
                .addField("Hành động", actionField, false);

        String fpPrefix = snapshot.fingerprint().length() >= 16
                ? snapshot.fingerprint().substring(0, 16)
                : snapshot.fingerprint();
        fingerprintByPrefix.put(guild.getIdLong() + ":" + fpPrefix, snapshot.fingerprint());

        List<Button> buttons = new ArrayList<>();
        buttons.add(Button.secondary(
                "antiscam:untimeout:" + snapshot.authorId() + ":" + fpPrefix,
                "Bỏ timeout"));
        buttons.add(Button.danger(
                "antiscam:ban:" + snapshot.authorId(),
                "Ban"));

        Optional<String> primaryDomain = snapshot.urls().stream()
                .map(ExtractedUrl::normalizedDomain)
                .filter(d -> !d.isEmpty() && d.length() <= 70)
                .findFirst();
        if (primaryDomain.isPresent()) {
            String domain = primaryDomain.get();
            buttons.add(Button.success("antiscam:allowdomain:" + domain, "Đánh dấu domain an toàn"));
            buttons.add(Button.danger("antiscam:blockdomain:" + domain, "Thêm domain vào blocklist"));
        }

        logChannel.sendMessageEmbeds(eb.build())
                .addComponents(ActionRow.of(buttons))
                .queue(null, err -> log.warn("Không gửi được mod log cho guild {}: {}", guild.getIdLong(), err.getMessage()));
    }

    public void handleButton(ButtonInteractionEvent event) {
        Guild guild = event.getGuild();
        Member moderator = event.getMember();
        if (guild == null || moderator == null) {
            event.reply(messages.get("common.error.guild_only")).setEphemeral(true).queue();
            return;
        }

        String id = event.getComponentId();
        String[] parts = id.split(":", 4);
        if (parts.length < 3) {
            return;
        }
        String action = parts[1];
        switch (action) {
            case "untimeout" -> handleUntimeout(event, guild, moderator, parts);
            case "ban" -> handleBanRequest(event, guild, moderator, parts);
            case "banconfirm" -> handleBanConfirm(event, guild, moderator, parts);
            case "bancancel" -> handleBanCancel(event, parts);
            case "allowdomain" -> handleDomainAction(event, guild, moderator, parts[2], true);
            case "blockdomain" -> handleDomainAction(event, guild, moderator, parts[2], false);
            default -> event.reply("Hành động không hợp lệ.").setEphemeral(true).queue();
        }
    }

    /**
     * Validates role hierarchy and safety constraints before allowing a moderator to ban a target.
     */
    static Optional<String> validateBanHierarchy(
            Member mod,
            Member self,
            Member target,
            long targetUserId,
            long ownerId
    ) {
        if (targetUserId == mod.getIdLong()) {
            return Optional.of("Không thể tự ban chính mình.");
        }
        if (targetUserId == self.getIdLong()) {
            return Optional.of("Không thể ban chính bot.");
        }
        if (targetUserId == ownerId) {
            return Optional.of("Không thể ban chủ server.");
        }
        if (target != null) {
            if (target.isOwner()) {
                return Optional.of("Không thể ban chủ server.");
            }
            if (!mod.canInteract(target)) {
                return Optional.of("Role của bạn thấp hơn hoặc ngang bằng thành viên này, không thể ban.");
            }
            if (!self.canInteract(target)) {
                return Optional.of("Role của bot thấp hơn hoặc ngang bằng thành viên này, không thể ban.");
            }
        }
        return Optional.empty();
    }

    private void handleUntimeout(ButtonInteractionEvent event, Guild guild, Member mod, String[] parts) {
        if (!mod.hasPermission(Permission.MODERATE_MEMBERS)) {
            event.reply(messages.get("common.error.no_permission")).setEphemeral(true).queue();
            return;
        }
        long targetUserId = Long.parseLong(parts[2]);
        String fpPrefix = parts.length >= 4 ? parts[3] : "";
        String fullFp = fingerprintByPrefix.getIfPresent(guild.getIdLong() + ":" + fpPrefix);
        if (fullFp != null) {
            tracker.ignoreFingerprint24h(guild.getIdLong(), fullFp);
        }
        guild.retrieveMemberById(targetUserId).queue(target -> {
            if (!guild.getSelfMember().hasPermission(Permission.MODERATE_MEMBERS)
                    || !guild.getSelfMember().canInteract(target)) {
                event.reply("Bot thiếu quyền gỡ timeout cho thành viên này.").setEphemeral(true).queue();
                return;
            }
            target.removeTimeout().reason("Bỏ timeout (false positive) bởi " + mod.getUser().getName()).queue(
                    ok -> {
                        log.info("Mod {} ({}) bỏ timeout cho user {} trong guild {}",
                                mod.getUser().getName(), mod.getIdLong(), targetUserId, guild.getIdLong());
                        event.reply("✅ Đã bỏ timeout cho <@" + targetUserId + "> và bỏ qua mẫu tin nhắn này trong 24 giờ (bởi "
                                + mod.getAsMention() + ").").queue();
                    },
                    err -> event.reply("Không gỡ được timeout: " + err.getMessage()).setEphemeral(true).queue()
            );
        }, err -> event.reply("Không tìm thấy thành viên trong server.").setEphemeral(true).queue());
    }

    private void handleBanRequest(ButtonInteractionEvent event, Guild guild, Member mod, String[] parts) {
        if (!mod.hasPermission(Permission.BAN_MEMBERS)) {
            event.reply("Bạn cần quyền Ban Members để dùng nút này.").setEphemeral(true).queue();
            return;
        }
        Member self = guild.getSelfMember();
        if (!self.hasPermission(Permission.BAN_MEMBERS)) {
            event.reply("Bot thiếu quyền Ban Members.").setEphemeral(true).queue();
            return;
        }
        long targetUserId = Long.parseLong(parts[2]);

        guild.retrieveMemberById(targetUserId).queue(
                target -> {
                    Optional<String> err = validateBanHierarchy(
                            mod, self, target, targetUserId, guild.getOwnerIdLong());
                    if (err.isPresent()) {
                        event.reply(err.get()).setEphemeral(true).queue();
                        return;
                    }
                    sendBanConfirmationPrompt(event, guild, mod, targetUserId);
                },
                failure -> {
                    if (failure instanceof ErrorResponseException ere
                            && ere.getErrorResponse() == ErrorResponse.UNKNOWN_MEMBER) {
                        Optional<String> err = validateBanHierarchy(
                                mod, self, null, targetUserId, guild.getOwnerIdLong());
                        if (err.isPresent()) {
                            event.reply(err.get()).setEphemeral(true).queue();
                            return;
                        }
                        sendBanConfirmationPrompt(event, guild, mod, targetUserId);
                    } else {
                        event.reply("Không kiểm tra được thành viên: " + failure.getMessage())
                                .setEphemeral(true).queue();
                    }
                }
        );
    }

    private void sendBanConfirmationPrompt(ButtonInteractionEvent event, Guild guild, Member mod, long targetUserId) {
        String offerId = UUID.randomUUID().toString().substring(0, 8);
        PendingBan pending = new PendingBan(
                offerId,
                guild.getIdLong(),
                targetUserId,
                mod.getIdLong(),
                event.getChannel().getIdLong(),
                event.getMessageIdLong()
        );
        pendingBans.put(offerId, pending);

        var embed = EmbedFactory.warning(
                "⚠️ Xác nhận Ban thành viên",
                "Bạn có chắc chắn muốn ban <@" + targetUserId + "> (`" + targetUserId + "`)?\n"
                        + "Tin nhắn của người này trong 24 giờ gần nhất sẽ bị xóa. Lời nhắc hết hạn sau 60 giây."
        );
        event.replyEmbeds(embed)
                .addComponents(ActionRow.of(
                        Button.danger("antiscam:banconfirm:" + offerId, "✅ Xác nhận Ban"),
                        Button.secondary("antiscam:bancancel:" + offerId, "Hủy")
                ))
                .setEphemeral(true)
                .queue();
    }

    private void handleBanCancel(ButtonInteractionEvent event, String[] parts) {
        String offerId = parts[2];
        PendingBan pending = pendingBans.getIfPresent(offerId);
        if (pending != null && pending.modUserId() != event.getUser().getIdLong()) {
            event.reply("Chỉ người yêu cầu ban mới hủy được.").setEphemeral(true).queue();
            return;
        }
        pendingBans.invalidate(offerId);
        event.editMessageEmbeds(EmbedFactory.info("Đã hủy", "Đã hủy thao tác ban."))
                .setComponents(Collections.emptyList())
                .queue();
    }

    private void handleBanConfirm(ButtonInteractionEvent event, Guild guild, Member mod, String[] parts) {
        String offerId = parts[2];
        PendingBan pending = pendingBans.getIfPresent(offerId);
        if (pending == null || pending.guildId() != guild.getIdLong()) {
            event.editMessageEmbeds(EmbedFactory.error("Yêu cầu xác nhận ban đã hết hạn hoặc không tồn tại."))
                    .setComponents(Collections.emptyList())
                    .queue();
            return;
        }
        if (pending.modUserId() != mod.getIdLong()) {
            event.reply("Chỉ người đã bấm Ban ban đầu mới xác nhận được.").setEphemeral(true).queue();
            return;
        }
        pendingBans.invalidate(offerId);

        if (!mod.hasPermission(Permission.BAN_MEMBERS)) {
            event.editMessageEmbeds(EmbedFactory.error("Bạn không còn quyền Ban Members."))
                    .setComponents(Collections.emptyList())
                    .queue();
            return;
        }
        Member self = guild.getSelfMember();
        if (!self.hasPermission(Permission.BAN_MEMBERS)) {
            event.editMessageEmbeds(EmbedFactory.error("Bot thiếu quyền Ban Members."))
                    .setComponents(Collections.emptyList())
                    .queue();
            return;
        }

        long targetUserId = pending.targetUserId();
        guild.retrieveMemberById(targetUserId).queue(
                target -> {
                    Optional<String> err = validateBanHierarchy(
                            mod, self, target, targetUserId, guild.getOwnerIdLong());
                    if (err.isPresent()) {
                        event.editMessageEmbeds(EmbedFactory.error(err.get()))
                                .setComponents(Collections.emptyList())
                                .queue();
                        return;
                    }
                    executeBanAndNotify(event, guild, mod, pending);
                },
                failure -> {
                    if (failure instanceof ErrorResponseException ere
                            && ere.getErrorResponse() == ErrorResponse.UNKNOWN_MEMBER) {
                        Optional<String> err = validateBanHierarchy(
                                mod, self, null, targetUserId, guild.getOwnerIdLong());
                        if (err.isPresent()) {
                            event.editMessageEmbeds(EmbedFactory.error(err.get()))
                                    .setComponents(Collections.emptyList())
                                    .queue();
                            return;
                        }
                        executeBanAndNotify(event, guild, mod, pending);
                    } else {
                        event.editMessageEmbeds(EmbedFactory.error("Không thể kiểm tra thành viên: " + failure.getMessage()))
                                .setComponents(Collections.emptyList())
                                .queue();
                    }
                }
        );
    }

    private void executeBanAndNotify(
            ButtonInteractionEvent event,
            Guild guild,
            Member mod,
            PendingBan pending
    ) {
        long targetUserId = pending.targetUserId();
        guild.ban(UserSnowflake.fromId(targetUserId), 1, TimeUnit.DAYS)
                .reason("Anti-Scam Ban bởi " + mod.getUser().getName())
                .queue(
                        ok -> {
                            log.info("Mod {} ({}) đã BAN user {} trong guild {}",
                                    mod.getUser().getName(), mod.getIdLong(), targetUserId, guild.getIdLong());
                            event.editMessageEmbeds(EmbedFactory.success("🔨 Đã ban",
                                    "Đã ban <@" + targetUserId + "> bởi " + mod.getAsMention() + "."))
                                    .setComponents(Collections.emptyList())
                                    .queue();
                            lockModLogBanButtons(guild, pending);
                            publishBanNotification(guild, mod, targetUserId);
                        },
                        err -> event.editMessageEmbeds(EmbedFactory.error("Không thể ban: " + err.getMessage()))
                                .setComponents(Collections.emptyList())
                                .queue()
                );
    }

    private void lockModLogBanButtons(Guild guild, PendingBan pending) {
        TextChannel logChannel = guild.getTextChannelById(pending.logChannelId());
        if (logChannel == null) {
            return;
        }
        logChannel.retrieveMessageById(pending.logMessageId()).queue(
                msg -> {
                    List<MessageTopLevelComponent> updatedRows = new ArrayList<>();
                    for (var comp : msg.getComponents()) {
                        if (comp instanceof ActionRow row) {
                            List<Button> updatedButtons = row.getButtons().stream()
                                    .map(btn -> {
                                        String cid = btn.getCustomId();
                                        if (cid != null && (cid.startsWith("antiscam:untimeout:")
                                                || cid.startsWith("antiscam:ban:"))) {
                                            return btn.asDisabled();
                                        }
                                        return btn;
                                    })
                                    .toList();
                            updatedRows.add(ActionRow.of(updatedButtons));
                        } else {
                            updatedRows.add(comp);
                        }
                    }
                    if (!updatedRows.isEmpty()) {
                        msg.editMessageComponents(updatedRows).queue(null, e -> {});
                    }
                },
                e -> log.debug("Không khóa được nút mod-log {}: {}", pending.logMessageId(), e.getMessage())
        );
    }

    private void publishBanNotification(Guild guild, Member mod, long targetUserId) {
        GuildSettings settings = settingsRepo.get(guild.getIdLong());
        if (settings.banNotifyChannelId().isEmpty()) {
            return;
        }
        TextChannel notifyChannel = guild.getTextChannelById(settings.banNotifyChannelId().getAsLong());
        if (notifyChannel == null || !notifyChannel.canTalk()) {
            return;
        }
        var embed = EmbedFactory.builder(EmbedFactory.ERROR)
                .setTitle("🔨 Thông báo Ban thành viên")
                .addField("Thành viên", "<@" + targetUserId + "> (`" + targetUserId + "`)", true)
                .addField("Người xử lý", mod.getAsMention(), true)
                .addField("Lý do", "Vi phạm quy định chống spam / lừa đảo", false)
                .build();
        notifyChannel.sendMessageEmbeds(embed).queue(
                null,
                err -> log.warn("Không gửi được thông báo ban ở kênh {}: {}", notifyChannel.getIdLong(), err.getMessage())
        );
    }

    private void handleDomainAction(ButtonInteractionEvent event, Guild guild, Member mod, String domain, boolean allow) {
        if (!mod.hasPermission(Permission.MODERATE_MEMBERS) && !mod.hasPermission(Permission.MANAGE_SERVER)) {
            event.reply(messages.get("common.error.no_permission")).setEphemeral(true).queue();
            return;
        }
        if (allow) {
            settingsRepo.setDomainRule(guild.getIdLong(), domain, GuildSettingsRepository.DomainListType.ALLOW, mod.getIdLong());
            log.info("Mod {} đánh dấu domain '{}' an toàn trong guild {}", mod.getIdLong(), domain, guild.getIdLong());
            event.reply("✅ Đã đánh dấu `" + domain + "` an toàn cho server này (bởi " + mod.getAsMention() + ").").queue();
        } else {
            settingsRepo.setDomainRule(guild.getIdLong(), domain, GuildSettingsRepository.DomainListType.BLOCK, mod.getIdLong());
            log.info("Mod {} thêm domain '{}' vào blocklist guild {}", mod.getIdLong(), domain, guild.getIdLong());
            event.reply("🚫 Đã thêm `" + domain + "` vào blocklist của server này (bởi " + mod.getAsMention() + ").").queue();
        }
    }

    public static String buildDefangedSnippet(String rawContent) {
        if (rawContent == null || rawContent.isBlank()) {
            return "(không có nội dung văn bản)";
        }
        String defanged = UrlExtractor.defangText(rawContent.replace("```", "'''").trim());
        return defanged.length() > 300 ? defanged.substring(0, 297) + "..." : defanged;
    }
}
