package vn.thcbot.antiscam.rule;

import vn.thcbot.antiscam.domain.DomainBlocklist;
import vn.thcbot.antiscam.model.ExtractedUrl;
import vn.thcbot.antiscam.model.MessageSnapshot;
import vn.thcbot.antiscam.model.Signal;
import vn.thcbot.config.AntiScamConfig;
import vn.thcbot.config.GuildSettings;

import java.util.Optional;

/**
 * Rule matching domains present in global phishing feeds or guild blocklists (score 100, hardBlock).
 */
public final class BlocklistDomainRule implements DetectionRule {
    public static final String ID = "blocklist-domain";

    private final DomainBlocklist blocklist;
    private final AntiScamConfig config;

    public BlocklistDomainRule(DomainBlocklist blocklist, AntiScamConfig config) {
        this.blocklist = blocklist;
        this.config = config;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Optional<Signal> evaluate(MessageSnapshot msg, GuildSettings settings) {
        for (ExtractedUrl url : msg.urls()) {
            if (blocklist.isBlocked(url.normalizedDomain(), url.fullNormalizedHost(), settings, config.allowedDomains())) {
                return Optional.of(new Signal(
                        ID,
                        100,
                        "Domain nằm trong danh sách lừa đảo: " + url.normalizedDomain(),
                        true
                ));
            }
        }
        return Optional.empty();
    }
}
