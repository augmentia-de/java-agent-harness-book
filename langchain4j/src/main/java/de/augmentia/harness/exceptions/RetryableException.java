package de.augmentia.harness.exceptions;

/**
 * Signals a temporary model/provider failure where a retry with backoff may
 * succeed (for example HTTP 429, 5xx, timeouts or I/O errors).
 */
public class RetryableException extends RuntimeException {
    public RetryableException(String message) {
        super(message);
    }

    public RetryableException(String message, Throwable cause) {
        super(message, cause);
    }
}
