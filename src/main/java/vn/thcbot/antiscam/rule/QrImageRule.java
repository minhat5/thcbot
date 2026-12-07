package vn.thcbot.antiscam.rule;

import vn.thcbot.antiscam.model.AttachmentInfo;
import vn.thcbot.antiscam.model.MessageSnapshot;
import vn.thcbot.antiscam.model.Signal;
import vn.thcbot.config.GuildSettings;

import java.util.List;
import java.util.Optional;

/**
 * Flags messages containing an image attachment paired with QR/login-phishing keywords.
 */
public final class QrImageRule implements DetectionRule {
    public static final String ID = "qr-image";
    private static final List<String> QR_KEYWORDS = List.of("scan", "qr", "verify", "quét mã", "xác minh");

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Optional<Signal> evaluate(MessageSnapshot msg, GuildSettings settings) {
        boolean hasImage = msg.attachments().stream().anyMatch(AttachmentInfo::image);
        if (!hasImage || msg.normalizedText() == null) {
            return Optional.empty();
        }
        for (String kw : QR_KEYWORDS) {
            if (msg.normalizedText().contains(kw)) {
                return Optional.of(new Signal(
                        ID,
                        30,
                        "Ảnh kèm từ khóa QR/xác minh ('" + kw + "')",
                        false
                ));
            }
        }
        return Optional.empty();
    }
}
