package vn.thcbot.antiscam.rule;

import vn.thcbot.antiscam.model.MessageSnapshot;
import vn.thcbot.antiscam.model.Signal;
import vn.thcbot.config.AntiScamConfig;
import vn.thcbot.config.GuildSettings;

import java.util.Optional;

/**
 * Rule flagging messages with excessive user/role mentions or unauthorized {@code @everyone}/{@code @here}.
 */
public final class MassMentionRule implements DetectionRule {
    public static final String ID = "mass-mention";

    private final AntiScamConfig config;

    public MassMentionRule(AntiScamConfig config) {
        this.config = config;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Optional<Signal> evaluate(MessageSnapshot msg, GuildSettings settings) {
        if (msg.mentionsEveryoneWithoutPermission()) {
            return Optional.of(new Signal(
                    ID,
                    30,
                    "Mention @everyone/@here không hợp lệ",
                    false
            ));
        }
        if (msg.userAndRoleMentionCount() >= config.massMentionThreshold()) {
            return Optional.of(new Signal(
                    ID,
                    30,
                    "Mention hàng loạt (" + msg.userAndRoleMentionCount() + " lượt)",
                    false
            ));
        }
        return Optional.empty();
    }
}
