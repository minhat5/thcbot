package vn.thcbot.antiscam.rule;

import vn.thcbot.antiscam.model.MessageSnapshot;
import vn.thcbot.antiscam.model.Signal;
import vn.thcbot.config.AntiScamConfig;
import vn.thcbot.config.GuildSettings;

import java.time.Duration;
import java.util.Optional;

/**
 * Adds risk score (+15) for newly created accounts or newly joined members,
 * only when at least one other detection rule already fired.
 */
public final class NewAccountRule implements DetectionRule {
    public static final String ID = "new-account";

    private final AntiScamConfig config;

    public NewAccountRule(AntiScamConfig config) {
        this.config = config;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean requiresOtherSignal() {
        return true;
    }

    @Override
    public Optional<Signal> evaluate(MessageSnapshot msg, GuildSettings settings) {
        boolean newAccount = msg.accountCreatedAt() != null
                && Duration.between(msg.accountCreatedAt(), msg.messageTimestamp()).compareTo(config.newAccountAge()) < 0;
        boolean newMember = msg.memberJoinedAt() != null
                && Duration.between(msg.memberJoinedAt(), msg.messageTimestamp()).compareTo(config.newMemberAge()) < 0;

        if (!newAccount && !newMember) {
            return Optional.empty();
        }
        String reason = newAccount ? "Tài khoản mới tạo" : "Mới tham gia server";
        return Optional.of(new Signal(ID, 15, reason, false));
    }
}
