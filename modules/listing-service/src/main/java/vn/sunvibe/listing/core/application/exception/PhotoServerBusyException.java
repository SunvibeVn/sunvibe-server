package vn.sunvibe.listing.core.application.exception;

import java.io.Serial;

/**
 * This instance takes no further photo body now (listing-publish E06-S11 spec 4.3 row 7), or sends no further image
 * (E06-S13 spec 4.2 row 8): 503 MEDIA_SERVER_BUSY with {@code Retry-After}. Nothing of the photo was claimed or read.
 */
public class PhotoServerBusyException extends RuntimeException {

    public static final long RETRY_AFTER_SECONDS = 10;

    @Serial
    private static final long serialVersionUID = 1L;

    public PhotoServerBusyException() {
        super("The server is busy. Try again in a moment.");
    }
}
