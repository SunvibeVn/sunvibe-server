package vn.sunvibe.listing.core.application.exception;

import java.io.Serial;

/**
 * The path names an image of a photo that is none of {@code thumbnail}, {@code preview} and {@code full}
 * (listing-publish E06-S13 spec 4.2 row 4): 400 VALIDATION_FAILED on the field {@link #FIELD}. The word itself is not
 * repeated.
 */
public class PhotoVariantUnknownException extends RuntimeException {

    public static final String FIELD = "variant";

    @Serial
    private static final long serialVersionUID = 1L;

    public PhotoVariantUnknownException() {
        super("A photo has the images thumbnail, preview and full.");
    }
}
