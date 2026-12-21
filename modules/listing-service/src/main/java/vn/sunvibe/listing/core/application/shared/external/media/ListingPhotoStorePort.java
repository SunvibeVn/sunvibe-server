package vn.sunvibe.listing.core.application.shared.external.media;

import java.io.InputStream;

/**
 * The listing's private quarantine (listing-publish E06-S11 spec 5.6; ADR-013 decision 2: listing has its own buckets
 * and tokens). Each attempt writes one object of its own; its key names no listing, unit, person or place.
 */
public interface ListingPhotoStorePort {

    /**
     * Writes the attempt's object, only if there is none yet, and answers its key.
     *
     * @throws PhotoStoreUnavailableException the store failed or did not answer in time
     * @throws IllegalStateException an object of this attempt exists already: a defect, and nothing is overwritten
     */
    String put(String photoId, String claimToken, InputStream content, long length);

    /**
     * Deletes the object of an attempt that was not committed; a missing one is no error.
     *
     * @throws PhotoStoreUnavailableException the store failed or did not answer in time
     */
    void delete(String key);
}
