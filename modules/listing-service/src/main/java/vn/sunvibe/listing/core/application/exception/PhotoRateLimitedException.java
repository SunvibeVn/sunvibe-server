package vn.sunvibe.listing.core.application.exception;

import java.io.Serial;

/**
 * A user reached a limit of their own: 429 RATE_LIMITED with {@code Retry-After} in seconds, at least 1. The field is
 * {@code records} (photo records in an hour) or {@code bodies} (uploads at a time) for an uploader (listing-publish
 * E06-S11 spec 4.2 row 15, 4.3 row 15), {@code concurrency} (images at a time) or {@code budget} (images in an hour) for a
 * reader (E06-S13 spec 4.2 rows 7, 9).
 */
public class PhotoRateLimitedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final String field;
    private final long retryAfterSeconds;

    public PhotoRateLimitedException(String field, long retryAfterSeconds) {
        super("Too many photo requests. Try again later.");
        this.field = field;
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    public String getField() {
        return field;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
