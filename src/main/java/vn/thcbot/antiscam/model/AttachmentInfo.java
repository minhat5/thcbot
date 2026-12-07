package vn.thcbot.antiscam.model;

/**
 * Immutable metadata of an attachment on a Discord message.
 */
public record AttachmentInfo(
        String fileName,
        long sizeBytes,
        boolean image
) {
}
