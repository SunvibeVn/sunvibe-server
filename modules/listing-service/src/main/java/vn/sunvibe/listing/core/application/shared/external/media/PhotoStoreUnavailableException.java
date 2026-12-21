package vn.sunvibe.listing.core.application.shared.external.media;

import java.io.Serial;

/**
 * The photo store failed or did not answer in time (listing-publish E06-S11 spec 4.3 row 18): 503
 * MEDIA_STORE_UNAVAILABLE. Neither the message nor the cause holds a key, bucket or endpoint.
 */
public class PhotoStoreUnavailableException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public PhotoStoreUnavailableException(Throwable causeOrNull) {
        super("The photo store is not available.", causeOrNull);
    }
}
