package vn.thcbot.antiscam.model;

import java.util.List;

/**
 * Aggregated scoring outcome for a {@link MessageSnapshot}.
 */
public record Verdict(
        Severity severity,
        int totalScore,
        List<Signal> signals
) {
    public boolean requiresAction() {
        return severity != Severity.CLEAN;
    }
}
