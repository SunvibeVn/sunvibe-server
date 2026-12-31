package vn.sunvibe.listing.core.application.shared.external.media;

import vn.sunvibe.media.common.VariantKind;

import java.time.Duration;

/**
 * The public photo store as the copy worker sees it: it can only add (ADR-013 amendment, point 6; listing-publish E06-S14
 * spec 5.8).
 */
public interface PublicPhotoPutPort {

    enum Outcome {
        CREATED,
        /** The random name was taken: nothing was written. */
        KEY_TAKEN
    }

    /**
     * Writes one of the two files of a copy, only if its key does not exist yet.
     *
     * @param atMost the time the caller has left; a call never takes more than 10 seconds
     * @throws PhotoStoreUnavailableException the store failed or did not answer in time: the file may be there or not
     */
    Outcome put(String imageId, VariantKind kind, byte[] content, Duration atMost);
}
