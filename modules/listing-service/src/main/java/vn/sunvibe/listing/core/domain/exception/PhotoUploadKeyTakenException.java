package vn.sunvibe.listing.core.domain.exception;

/**
 * The uploader has used this upload key for another photo (listing-publish E06-S11 spec 4.2 row 10b): the unique key
 * (uploader, upload key) refused the row, which only two creates on different listings meet. It is never a replay, and
 * the create's transaction rolls back.
 */
public class PhotoUploadKeyTakenException extends RuntimeException {

    public PhotoUploadKeyTakenException(Throwable causeOrNull) {
        super("The upload key is already used by this uploader.", causeOrNull);
    }
}
