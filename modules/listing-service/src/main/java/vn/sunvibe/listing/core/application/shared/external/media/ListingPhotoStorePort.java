package vn.sunvibe.listing.core.application.shared.external.media;

import java.io.InputStream;
import java.util.Optional;

/**
 * The listing's private store as the requests use it (listing-publish E06-S11 spec 5.6, E06-S13 spec 5.6; ADR-013
 * decision 2: listing has its own buckets and tokens): an upload writes one object per attempt to the quarantine, a
 * staff read opens a processed copy. A key names no listing, unit, person or place.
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

    /**
     * Opens the processed copy behind the key; empty when the store has no such object.
     *
     * @throws PhotoStoreUnavailableException the store failed, did not answer in time or had no connection free
     */
    Optional<OpenedPhotoVariant> openVariant(String key);
}
