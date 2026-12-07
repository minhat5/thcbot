package vn.thcbot.common;

/**
 * Exception representing an error safe and friendly to show directly to Discord users.
 * Stack traces are intentionally not logged for these exceptions.
 */
public class UserFacingException extends RuntimeException {
    public UserFacingException(String message) {
        super(message);
    }

    public UserFacingException(String message, Throwable cause) {
        super(message, cause);
    }
}
