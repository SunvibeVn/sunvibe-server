package vn.sunvibe.listing.core.presentation.exception;

import java.io.Serial;

/**
 * The JSON body of a photo create is larger than {@link #MAX_BODY_BYTES} (listing-publish E06-S11 spec 4.2 row 2):
 * thrown by the counting stream of
 * {@link vn.sunvibe.listing.core.presentation.filter.ListingPhotoBodyLimitFilter} while the body is read, and answered
 * 413 PAYLOAD_TOO_LARGE.
 */
public class PhotoBodyTooLargeException extends RuntimeException {

    /** 16 KiB, far above any create body. */
    public static final int MAX_BODY_BYTES = 16 * 1024;

    public static final String MESSAGE = "Request body is larger than 16 KiB.";

    @Serial
    private static final long serialVersionUID = 1L;

    public PhotoBodyTooLargeException() {
        super(MESSAGE);
    }
}
