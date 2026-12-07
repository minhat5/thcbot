package vn.thcbot.antiscam.model;

/**
 * Individual detection rule output.
 */
public record Signal(
        String ruleId,
        int score,
        String reason,
        boolean hardBlock
) {
}
