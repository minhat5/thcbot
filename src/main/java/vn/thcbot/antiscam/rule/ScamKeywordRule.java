package vn.thcbot.antiscam.rule;

import vn.thcbot.antiscam.model.MessageSnapshot;
import vn.thcbot.antiscam.model.Signal;
import vn.thcbot.config.AntiScamConfig;
import vn.thcbot.config.GuildSettings;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Rule matching configured scam phrases (+20 per matched phrase, capped at 40).
 */
public final class ScamKeywordRule implements DetectionRule {
    public static final String ID = "scam-keyword";

    private final AntiScamConfig config;

    public ScamKeywordRule(AntiScamConfig config) {
        this.config = config;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Optional<Signal> evaluate(MessageSnapshot msg, GuildSettings settings) {
        String text = msg.normalizedText();
        if (text == null || text.isEmpty()) {
            return Optional.empty();
        }
        List<String> matched = new ArrayList<>();
        for (String kw : config.scamKeywords()) {
            if (!kw.isEmpty() && text.contains(kw)) {
                matched.add(kw);
                if (matched.size() >= 2) {
                    break;
                }
            }
        }
        if (matched.isEmpty()) {
            return Optional.empty();
        }
        int score = Math.min(40, matched.size() * 20);
        return Optional.of(new Signal(
                ID,
                score,
                "Khớp từ khóa lừa đảo: " + String.join(", ", matched),
                false
        ));
    }
}
