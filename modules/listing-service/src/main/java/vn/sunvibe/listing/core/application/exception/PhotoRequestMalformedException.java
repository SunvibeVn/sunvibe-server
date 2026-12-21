package vn.sunvibe.listing.core.application.exception;

import java.io.Serial;

/**
 * A photo's content upload cannot be processed (listing-publish E06-S11 spec 4.3 rows 2, 3, 5, 13, 16 and 17,
 * E06S11-P16): 415 MALFORMED_REQUEST on {@code Content-Type}, or 400 MALFORMED_REQUEST on {@code Content-Length},
 * {@code Content-Digest} or {@code body}. It carries the field's name, never a value.
 */
public class PhotoRequestMalformedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final String field;
    private final boolean unsupportedMediaType;

    public PhotoRequestMalformedException(String field, boolean unsupportedMediaType) {
        super(unsupportedMediaType ? "The request cannot be processed." : "Request body could not be read.");
        this.field = field;
        this.unsupportedMediaType = unsupportedMediaType;
    }

    public String getField() {
        return field;
    }

    /** 415 instead of 400. */
    public boolean isUnsupportedMediaType() {
        return unsupportedMediaType;
    }
}
