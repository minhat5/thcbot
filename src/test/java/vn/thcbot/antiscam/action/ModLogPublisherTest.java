package vn.thcbot.antiscam.action;

import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.SelfMember;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.entities.UserSnowflake;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.unions.MessageChannelUnion;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.interactions.components.buttons.ButtonInteraction;
import net.dv8tion.jda.api.requests.restaction.AuditableRestAction;
import net.dv8tion.jda.api.requests.restaction.CacheRestAction;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;
import net.dv8tion.jda.api.requests.restaction.interactions.MessageEditCallbackAction;
import net.dv8tion.jda.api.requests.restaction.interactions.ReplyCallbackAction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.thcbot.antiscam.domain.DomainBlocklist;
import vn.thcbot.antiscam.rule.MessageFingerprintTracker;
import vn.thcbot.common.Messages;
import vn.thcbot.persistence.Database;
import vn.thcbot.persistence.GuildSettingsRepository;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

class ModLogPublisherTest {

    @Test
    void validateBanHierarchyEnforcesAllSafetyChecks() {
        Member mod = proxyMember(10L, "ModUser", false, true, true);
        Member self = proxyMember(20L, "THCBot", false, true, true);
        Member targetHigherThanMod = proxyMember(30L, "Target", false, false, true);
        Member targetHigherThanBot = proxyMember(30L, "Target", false, true, false);
        Member ownerTarget = proxyMember(30L, "Owner", true, true, true);
        Member validTarget = proxyMember(30L, "Valid", false, true, true);

        Member modCheckingHigher = proxyMember(10L, "ModUser", false, false, true);
        Member botCheckingHigher = proxyMember(20L, "THCBot", false, false, true);

        // Self-ban, bot-ban, owner-ban (by ID & by isOwner)
        assertThat(ModLogPublisher.validateBanHierarchy(mod, self, validTarget, 10L, 1L)).isPresent();
        assertThat(ModLogPublisher.validateBanHierarchy(mod, self, validTarget, 20L, 1L)).isPresent();
        assertThat(ModLogPublisher.validateBanHierarchy(mod, self, validTarget, 1L, 1L)).isPresent();
        assertThat(ModLogPublisher.validateBanHierarchy(mod, self, ownerTarget, 30L, 1L)).isPresent();

        // Mod lower/equal role rejected
        assertThat(ModLogPublisher.validateBanHierarchy(modCheckingHigher, self, targetHigherThanMod, 30L, 1L))
                .get().asString().contains("Role của bạn");

        // Bot lower/equal role rejected
        assertThat(ModLogPublisher.validateBanHierarchy(mod, botCheckingHigher, targetHigherThanBot, 30L, 1L))
                .get().asString().contains("Role của bot");

        // Valid hierarchy & already-left non-owner member pass
        assertThat(ModLogPublisher.validateBanHierarchy(mod, self, validTarget, 30L, 1L)).isEmpty();
        assertThat(ModLogPublisher.validateBanHierarchy(mod, self, null, 30L, 1L)).isEmpty();
    }

    @Test
    void twoStepBanConfirmsLocksButtonsAndSendsBanNotification(@TempDir Path tmpDir) {
        Path dbFile = tmpDir.resolve("test.db");
        try (Database db = new Database(dbFile.toString());
             DomainBlocklist blocklist = new DomainBlocklist(tmpDir, List.of(), Duration.ofHours(6), m -> {})) {

            GuildSettingsRepository settingsRepo = new GuildSettingsRepository(db);
            long guildId = 100L;
            long modLogChannelId = 200L;
            long banNotifyChannelId = 300L;
            long targetUserId = 500L;
            long modUserId = 10L;

            settingsRepo.updateModLogChannel(guildId, modLogChannelId);
            settingsRepo.updateBanNotifyChannel(guildId, banNotifyChannelId);

            ModLogPublisher publisher = new ModLogPublisher(
                    settingsRepo, new MessageFingerprintTracker(), blocklist, new Messages());

            User modUser = proxyUser(modUserId, "ModUser");
            Member mod = proxyMember(modUserId, "ModUser", false, true, true);
            SelfMember self = proxySelfMember(20L, true, true);
            Member target = proxyMember(targetUserId, "Scammer", false, true, true);

            AtomicBoolean banExecuted = new AtomicBoolean(false);
            AtomicBoolean notifySent = new AtomicBoolean(false);
            AtomicReference<Collection<?>> editedLogComponents = new AtomicReference<>();

            ActionRow originalRow = ActionRow.of(
                    Button.secondary("antiscam:untimeout:" + targetUserId + ":abcdef", "Bỏ timeout"),
                    Button.danger("antiscam:ban:" + targetUserId, "Ban"),
                    Button.success("antiscam:allowdomain:evil.com", "Đánh dấu domain an toàn")
            );
            Message originalLogMsg = proxyMessage(originalRow, editedLogComponents);
            TextChannel modLogCh = proxyTextChannel(modLogChannelId, true, originalLogMsg, new AtomicBoolean());
            TextChannel notifyCh = proxyTextChannel(banNotifyChannelId, true, null, notifySent);

            Guild guild = proxyGuild(guildId, 1L, self, target, modLogCh, notifyCh, banExecuted);

            // Step 1: Initial Ban click -> only shows ephemeral confirmation, MUST NOT ban yet
            List<ActionRow> promptRows = new ArrayList<>();
            ButtonInteractionEvent reqEvent = proxyButtonEvent(
                    guild, mod, modUser, modLogChannelId, 900L, "antiscam:ban:" + targetUserId, promptRows);

            publisher.handleButton(reqEvent);

            assertThat(banExecuted.get()).isFalse();
            assertThat(promptRows).hasSize(1);
            String confirmButtonId = promptRows.getFirst().getButtons().stream()
                    .map(Button::getCustomId)
                    .filter(id -> id != null && id.startsWith("antiscam:banconfirm:"))
                    .findFirst()
                    .orElseThrow();

            // Step 2: Confirm Ban -> executes ban, locks log buttons, sends ban notification to banNotifyChannelId
            ButtonInteractionEvent confirmEvent = proxyButtonEvent(
                    guild, mod, modUser, modLogChannelId, 901L, confirmButtonId, new ArrayList<>());

            publisher.handleButton(confirmEvent);

            assertThat(banExecuted.get()).isTrue();
            assertThat(notifySent.get()).isTrue();
            assertThat(editedLogComponents.get()).isNotNull();
            ActionRow lockedRow = (ActionRow) editedLogComponents.get().iterator().next();
            assertThat(lockedRow.getButtons().get(0).isDisabled()).isTrue();  // Bỏ timeout locked
            assertThat(lockedRow.getButtons().get(1).isDisabled()).isTrue();  // Ban locked
            assertThat(lockedRow.getButtons().get(2).isDisabled()).isFalse(); // Domain allow stays enabled
        }
    }

    private static User proxyUser(long id, String name) {
        return proxy(User.class, (p, m, a) -> switch (m.getName()) {
            case "getIdLong" -> id;
            case "getName" -> name;
            case "getAsMention" -> "<@" + id + ">";
            default -> defaultValue(m.getReturnType());
        });
    }

    private static Member proxyMember(long id, String name, boolean owner, boolean canInteract, boolean hasBanPerm) {
        User user = proxyUser(id, name);
        return proxy(Member.class, memberHandler(id, user, owner, canInteract, hasBanPerm));
    }

    private static SelfMember proxySelfMember(long id, boolean canInteract, boolean hasBanPerm) {
        User user = proxyUser(id, "THCBot");
        return proxy(SelfMember.class, memberHandler(id, user, false, canInteract, hasBanPerm));
    }

    private static InvocationHandler memberHandler(
            long id, User user, boolean owner, boolean canInteract, boolean hasBanPerm
    ) {
        return (p, m, a) -> switch (m.getName()) {
            case "getIdLong" -> id;
            case "getUser" -> user;
            case "getAsMention" -> "<@" + id + ">";
            case "isOwner" -> owner;
            case "canInteract" -> canInteract;
            case "hasPermission" -> {
                if (!hasBanPerm || a == null || a.length == 0) {
                    yield false;
                }
                if (a[0] == Permission.BAN_MEMBERS) {
                    yield true;
                }
                if (a[0] instanceof Permission[] perms) {
                    yield Arrays.asList(perms).contains(Permission.BAN_MEMBERS);
                }
                yield false;
            }
            default -> defaultValue(m.getReturnType());
        };
    }

    @SuppressWarnings("unchecked")
    private static Guild proxyGuild(
            long guildId,
            long ownerId,
            SelfMember self,
            Member target,
            TextChannel modLogCh,
            TextChannel notifyCh,
            AtomicBoolean banExecuted
    ) {
        return proxy(Guild.class, (p, m, a) -> switch (m.getName()) {
            case "getIdLong" -> guildId;
            case "getOwnerIdLong" -> ownerId;
            case "getSelfMember" -> self;
            case "retrieveMemberById" -> proxyCacheRestAction(target);
            case "getTextChannelById" -> {
                long chId = (long) a[0];
                if (chId == modLogCh.getIdLong()) {
                    yield modLogCh;
                }
                if (chId == notifyCh.getIdLong()) {
                    yield notifyCh;
                }
                yield null;
            }
            case "ban" -> {
                AuditableRestAction<Void> action = proxy(AuditableRestAction.class, (ap, am, aa) -> switch (am.getName()) {
                    case "reason" -> ap;
                    case "queue" -> {
                        banExecuted.set(true);
                        if (aa != null && aa.length >= 1 && aa[0] instanceof Consumer c) {
                            c.accept(null);
                        }
                        yield null;
                    }
                    default -> defaultValue(am.getReturnType());
                });
                yield action;
            }
            default -> defaultValue(m.getReturnType());
        });
    }

    private static TextChannel proxyTextChannel(
            long id,
            boolean canTalk,
            Message messageById,
            AtomicBoolean messageSent
    ) {
        return proxy(TextChannel.class, (p, m, a) -> switch (m.getName()) {
            case "getIdLong" -> id;
            case "canTalk" -> canTalk;
            case "retrieveMessageById" -> proxyCacheRestAction(messageById);
            case "sendMessageEmbeds" -> proxy(MessageCreateAction.class, (cp, cm, ca) -> {
                if ("queue".equals(cm.getName())) {
                    messageSent.set(true);
                    return null;
                }
                return cm.getReturnType().isInstance(cp) ? cp : defaultValue(cm.getReturnType());
            });
            default -> defaultValue(m.getReturnType());
        });
    }

    private static Message proxyMessage(ActionRow row, AtomicReference<Collection<?>> editedComponents) {
        return proxy(Message.class, (p, m, a) -> switch (m.getName()) {
            case "getComponents" -> List.of(row);
            case "editMessageComponents" -> {
                if (a != null && a.length == 1 && a[0] instanceof Collection<?> col) {
                    editedComponents.set(col);
                }
                yield proxy(net.dv8tion.jda.api.requests.restaction.MessageEditAction.class, (ep, em, ea) ->
                        em.getReturnType().isInstance(ep) ? ep : defaultValue(em.getReturnType()));
            }
            default -> defaultValue(m.getReturnType());
        });
    }

    private static ButtonInteractionEvent proxyButtonEvent(
            Guild guild,
            Member member,
            User user,
            long channelId,
            long messageId,
            String componentId,
            List<ActionRow> capturedReplyRows
    ) {
        MessageChannelUnion chUnion = proxy(MessageChannelUnion.class, (p, m, a) ->
                "getIdLong".equals(m.getName()) ? channelId : defaultValue(m.getReturnType()));
        ReplyCallbackAction replyAction = proxy(ReplyCallbackAction.class, (rp, rm, ra) -> {
            if ("addComponents".equals(rm.getName()) && ra != null && ra.length == 1) {
                if (ra[0] instanceof net.dv8tion.jda.api.components.MessageTopLevelComponent[] arr) {
                    for (var c : arr) {
                        if (c instanceof ActionRow ar) {
                            capturedReplyRows.add(ar);
                        }
                    }
                } else if (ra[0] instanceof ActionRow ar) {
                    capturedReplyRows.add(ar);
                }
                return rp;
            }
            return rm.getReturnType().isInstance(rp) ? rp : defaultValue(rm.getReturnType());
        });
        MessageEditCallbackAction editAction = proxy(MessageEditCallbackAction.class, (ep, em, ea) ->
                em.getReturnType().isInstance(ep) ? ep : defaultValue(em.getReturnType()));

        ButtonInteraction interaction = proxy(ButtonInteraction.class, (p, m, a) -> switch (m.getName()) {
            case "getGuild" -> guild;
            case "getMember" -> member;
            case "getUser" -> user;
            case "getChannel" -> chUnion;
            case "getMessageIdLong" -> messageId;
            case "getComponentId" -> componentId;
            case "deferReply", "replyEmbeds", "reply" -> replyAction;
            case "deferEdit", "editMessageEmbeds" -> editAction;
            default -> defaultValue(m.getReturnType());
        });
        return new ButtonInteractionEvent(null, 0L, interaction);
    }

    @SuppressWarnings("unchecked")
    private static <T> CacheRestAction<T> proxyCacheRestAction(T result) {
        return proxy(CacheRestAction.class, (p, m, a) -> {
            if ("queue".equals(m.getName()) && a != null && a.length >= 1 && a[0] instanceof Consumer c) {
                c.accept(result);
                return null;
            }
            return m.getReturnType().isInstance(p) ? p : defaultValue(m.getReturnType());
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> iface, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[]{iface}, handler);
    }

    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == double.class) return 0.0;
        return null;
    }
}
