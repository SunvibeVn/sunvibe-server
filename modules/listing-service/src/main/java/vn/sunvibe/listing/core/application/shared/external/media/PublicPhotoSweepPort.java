package vn.sunvibe.listing.core.application.shared.external.media;

import java.time.Duration;
import java.util.Collection;
import java.util.List;

/**
 * The public photo store as the sweep sees it: it lists whatever is there and deletes what no record explains (ADR-013
 * amendment, points 3 and 6; listing-publish E06-S14 spec 5.11).
 */
public interface PublicPhotoSweepPort {

    /** One page of keys in their order; {@code truncated} when more follow the last one. */
    record KeyPage(List<String> keys, boolean truncated) {

        public KeyPage {
            keys = List.copyOf(keys);
        }

        /** A key is the address of an image: only how many there are is printed. */
        @Override
        public String toString() {
            return "KeyPage[" + keys.size() + " keys, truncated=" + truncated + "]";
        }
    }

    /**
     * Up to 1,000 keys after the one given, whatever their form.
     *
     * @param atMost the time the caller has left; a call never takes more than 10 seconds
     * @throws PhotoStoreUnavailableException the store failed or did not answer in time
     */
    KeyPage list(String startAfterOrNull, Duration atMost);

    /** As {@link PublicPhotoDeletePort#delete}, for keys of any form. */
    void delete(Collection<String> keys, Duration atMost);
}
