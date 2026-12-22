package vn.sunvibe.survey.core.application.exception.media;

import java.io.Serial;

/**
 * This server could not write or read its private copy of a photo body: the spool disk is full or broken (survey-media
 * spec 4.4 step 2). The client is not at fault and the store was not called; the upload answers 503
 * MEDIA_STORE_UNAVAILABLE, so this exception never reaches a client.
 */
public class MediaSpoolUnavailableException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public MediaSpoolUnavailableException() {
        super("The photo spool is unavailable.");
    }
}
