package vn.thcbot.antiscam.rule;

import vn.thcbot.antiscam.model.MessageSnapshot;
import vn.thcbot.antiscam.model.Signal;
import vn.thcbot.config.GuildSettings;

import java.util.Optional;

/**
 * Pure detection rule interface. Implementations must NOT call Discord APIs or databases.
 */
public interface DetectionRule {
    String id();

    Optional<Signal> evaluate(MessageSnapshot msg, GuildSettings settings);

    /**
     * When true, this rule's score is only applied if at least one non-dependent rule also matched.
     */
    default boolean requiresOtherSignal() {
        return false;
    }
}
