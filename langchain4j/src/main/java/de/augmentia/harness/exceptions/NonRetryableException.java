package de.augmentia.harness.exceptions;

/**
 * Signals a configuration, authentication or protocol error that will not
 * improve by retrying (for example HTTP 400, 401, 403 or 404).
 */
public class NonRetryableException extends RuntimeException {
    public NonRetryableException(String message) {
        super(message);
    }

    public NonRetryableException(String message, Throwable cause) {
        super(message, cause);
    }
}
