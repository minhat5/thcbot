package vn.thcbot.antiscam.rule;

import vn.thcbot.antiscam.domain.UrlExtractor;
import vn.thcbot.antiscam.model.ExtractedUrl;
import vn.thcbot.antiscam.model.MessageSnapshot;
import vn.thcbot.antiscam.model.Signal;
import vn.thcbot.config.AntiScamConfig;
import vn.thcbot.config.GuildSettings;

import java.util.List;
import java.util.Optional;

/**
 * Rule detecting typosquatting, homoglyph/punycode impersonation, and brand-keyword phishing domains.
 */
public final class LookalikeDomainRule implements DetectionRule {
    public static final String ID = "lookalike-domain";

    private static final List<String> OFFICIAL_TARGETS = List.of(
            "discord.com",
            "discord.gift",
            "discord.gg",
            "discordapp.com",
            "steamcommunity.com",
            "steampowered.com"
    );

    private final AntiScamConfig config;

    public LookalikeDomainRule(AntiScamConfig config) {
        this.config = config;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Optional<Signal> evaluate(MessageSnapshot msg, GuildSettings settings) {
        for (ExtractedUrl url : msg.urls()) {
            String domain = url.normalizedDomain();
            if (domain.isEmpty()) {
                continue;
            }
            boolean spoofedIdn = isSpoofedIdn(url);
            if (!spoofedIdn && isAllowed(domain, settings)) {
                continue;
            }
            if (OFFICIAL_TARGETS.contains(domain)) {
                if (spoofedIdn) {
                    return Optional.of(new Signal(
                            ID,
                            70,
                            "Domain punycode/homoglyph giả mạo " + domain + ": " + url.fullNormalizedHost(),
                            false
                    ));
                }
                continue;
            }

            String skeleton = UrlExtractor.skeletonForLookalike(domain);
            for (String target : OFFICIAL_TARGETS) {
                int dist = UrlExtractor.levenshtein(domain, target);
                int skelDist = UrlExtractor.levenshtein(skeleton, target);
                if ((dist >= 1 && dist <= 3) || skelDist <= 3) {
                    return Optional.of(new Signal(
                            ID,
                            70,
                            "Domain giả mạo giống " + target + ": " + domain,
                            false
                    ));
                }
            }

            String labelPart = stripTld(skeleton);
            for (String brand : config.protectedBrands()) {
                if (labelPart.contains(brand)) {
                    return Optional.of(new Signal(
                            ID,
                            70,
                            "Domain chứa tên thương hiệu '" + brand + "' nhưng không phải trang chính thức: " + domain,
                            false
                    ));
                }
                for (String token : labelPart.split("[-.]")) {
                    if (token.length() >= 4 && brand.length() >= 4
                            && UrlExtractor.levenshtein(token, brand) <= 1) {
                        return Optional.of(new Signal(
                                ID,
                                70,
                                "Domain giả mạo thương hiệu '" + brand + "': " + domain,
                                false
                        ));
                    }
                }
            }
        }
        return Optional.empty();
    }

    private boolean isAllowed(String domain, GuildSettings settings) {
        return config.allowedDomains().contains(domain) || settings.allowedDomains().contains(domain);
    }

    private static boolean isSpoofedIdn(ExtractedUrl url) {
        String host = url.fullNormalizedHost();
        if (host.contains("xn--")) {
            return true;
        }
        for (int i = 0; i < host.length(); i++) {
            if (host.charAt(i) > 127) {
                return true;
            }
        }
        return false;
    }

    private static String stripTld(String domain) {
        int lastDot = domain.lastIndexOf('.');
        return lastDot > 0 ? domain.substring(0, lastDot) : domain;
    }
}
