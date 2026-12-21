package vn.sunvibe.listing.core.application.exception;

import java.io.Serial;

/**
 * An uploader reached a limit of their own (listing-publish E06-S11 spec 4.2 row 15, 4.3 row 15): 429 RATE_LIMITED on
 * the field {@code records} (photo records in an hour) or {@code bodies} (uploads at a time), with {@code Retry-After}
 * in seconds, at least 1.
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
