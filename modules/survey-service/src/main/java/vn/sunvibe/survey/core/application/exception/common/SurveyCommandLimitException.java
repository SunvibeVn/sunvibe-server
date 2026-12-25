package vn.sunvibe.survey.core.application.exception.common;

import java.io.Serial;

/**
 * The caller has too many survey commands in progress at the same time (SV-473): this one did not begin, and the same
 * request may be sent again. 429 RATE_LIMITED with {@code Retry-After} in seconds.
 */
public class SurveyCommandLimitException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /** A command in progress mostly ends within seconds; each of its waits for a lock has a limit. */
    private static final long RETRY_AFTER_SECONDS = 2;

    public SurveyCommandLimitException() {
        super("Too many changes at the same time. Nothing was stored. Try again.");
    }

    public long getRetryAfterSeconds() {
        return RETRY_AFTER_SECONDS;
    }
}
