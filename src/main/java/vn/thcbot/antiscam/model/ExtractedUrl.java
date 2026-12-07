package vn.thcbot.antiscam.model;

import java.util.Optional;

/**
 * URL extracted from message text or embed, including optional masked-link display domain.
 */
public record ExtractedUrl(
        String rawUrl,
        String normalizedDomain,
        String fullNormalizedHost,
        boolean hasScheme,
        Optional<String> maskedDisplayDomain
) {
}
