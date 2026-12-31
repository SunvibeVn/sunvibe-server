package vn.sunvibe.listing.core.application.shared.external.imagehost;

import java.io.Serial;

/**
 * The image host refused a call, did not answer it in time, or none is configured (listing-publish E06-S14 spec 5.9). It has
 * no cause: what an HTTP client says can hold an address or a token.
 */
public class ImageHostUnavailableException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public ImageHostUnavailableException() {
        super("The image host is not available.");
    }
}
