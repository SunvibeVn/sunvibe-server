package vn.sunvibe.survey.core.application.exception.checklist;

import java.io.Serial;

/**
 * A group save that the same client may send again later: the caller has none left or too many in progress (SV-444), or
 * another transaction held a row, or the save itself lasted, for too long (SV-452). 429 RATE_LIMITED with
 * {@code Retry-After} in seconds.
 */
public class ChecklistRateLimitedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final long retryAfterSeconds;

    public ChecklistRateLimitedException(long retryAfterSeconds) {
        this("Too many saves. Try again later.", retryAfterSeconds, null);
    }

    private ChecklistRateLimitedException(String message, long retryAfterSeconds, Throwable cause) {
        super(message, cause);
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    /** A row the save needs was not free in time, or the save did not end in time; nothing of it is stored. */
    public static ChecklistRateLimitedException rowHeld(Throwable cause) {
        return new ChecklistRateLimitedException("Another change is still running. Try again later.", 2, cause);
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
