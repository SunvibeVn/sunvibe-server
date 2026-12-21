package vn.sunvibe.listing.core.application.exception;

import java.io.Serial;

/** A photo's content upload declares more than 20 MiB (listing-publish E06-S11 spec 4.3 row 4): 413 PAYLOAD_TOO_LARGE. */
public class PhotoContentTooLargeException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public PhotoContentTooLargeException() {
        super("The photo is larger than 20 MB.");
    }
}
