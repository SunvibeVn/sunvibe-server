package vn.sunvibe.shared.transaction;

import java.io.Serial;

/**
 * A command ended because another transaction held a row, or because the command lasted, for too long (SV-461);
 * its transaction was rolled back, so nothing of it is stored and the same request may be sent again. 503
 * CHANGE_IN_PROGRESS with {@code Retry-After} in seconds, from the exception handler of each module.
 */
public class ChangeInProgressException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;
    private static final long RETRY_AFTER_SECONDS = 2;

    public ChangeInProgressException(Throwable cause) {
        super("Somebody is changing this right now. Nothing was stored. Try again.", cause);
    }

    public long getRetryAfterSeconds() {
        return RETRY_AFTER_SECONDS;
    }
}
