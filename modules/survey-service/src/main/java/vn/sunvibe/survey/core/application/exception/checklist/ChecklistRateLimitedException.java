package vn.sunvibe.survey.core.application.exception.checklist;

import java.io.Serial;

/** The caller has used the group saves of the minute: 429 RATE_LIMITED with {@code Retry-After} in seconds (SV-444). */
public class ChecklistRateLimitedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final long retryAfterSeconds;

    public ChecklistRateLimitedException(long retryAfterSeconds) {
        super("Too many saves. Try again later.");
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
