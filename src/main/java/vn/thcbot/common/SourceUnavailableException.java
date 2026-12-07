package vn.thcbot.common;

/**
 * Thrown when an external audio source (e.g. YouTube) is blocked or temporarily unavailable.
 */
public class SourceUnavailableException extends RuntimeException {
    public SourceUnavailableException(String message) {
        super(message);
    }

    public SourceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
