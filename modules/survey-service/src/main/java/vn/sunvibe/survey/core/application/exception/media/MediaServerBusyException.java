package vn.sunvibe.survey.core.application.exception.media;

import java.io.Serial;

/**
 * The instance has no room for another photo body or read (survey-media spec A-3, A-25), or an upload waited too long
 * for a row that another transaction holds (SV-461), or the caller has too many photo
 * starts in progress (SV-473): 503 MEDIA_SERVER_BUSY with {@code Retry-After} in seconds.
 */
public class MediaServerBusyException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final long retryAfterSeconds;

    public MediaServerBusyException(long retryAfterSeconds) {
        this(retryAfterSeconds, null);
    }

    public MediaServerBusyException(long retryAfterSeconds, Throwable cause) {
        super("The server is busy. Try again in a moment.", cause);
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
