package vn.thcbot.antiscam.rule;

import vn.thcbot.antiscam.model.ExtractedUrl;
import vn.thcbot.antiscam.model.MessageSnapshot;
import vn.thcbot.antiscam.model.Signal;
import vn.thcbot.config.GuildSettings;

import java.util.Optional;

/**
 * Rule detecting markdown links whose displayed domain differs from the actual destination domain.
 */
public final class MaskedLinkRule implements DetectionRule {
    public static final String ID = "masked-link";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Optional<Signal> evaluate(MessageSnapshot msg, GuildSettings settings) {
        for (ExtractedUrl url : msg.urls()) {
            if (url.maskedDisplayDomain().isPresent()) {
                return Optional.of(new Signal(
                        ID,
                        50,
                        "Link ẩn địa chỉ: hiển thị '" + url.maskedDisplayDomain().get()
                                + "' nhưng trỏ tới '" + url.normalizedDomain() + "'",
                        false
                ));
            }
        }
        return Optional.empty();
    }
}
