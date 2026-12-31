package vn.sunvibe.listing.core.application.shared.external.media;

import java.time.Duration;
import java.util.Collection;

/** The public photo store as the removals see it: they can only delete (ADR-013 amendment, point 6). */
public interface PublicPhotoDeletePort {

    /**
     * Deletes the keys in one call; one that is not there is no error.
     *
     * @param atMost the time the caller has left; a call never takes more than 10 seconds
     * @throws PhotoStoreUnavailableException the store failed, kept a key or did not answer in time
     */
    void delete(Collection<String> keys, Duration atMost);
}
