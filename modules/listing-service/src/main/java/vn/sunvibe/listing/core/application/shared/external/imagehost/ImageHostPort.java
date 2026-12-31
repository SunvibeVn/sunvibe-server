package vn.sunvibe.listing.core.application.shared.external.imagehost;

import java.time.Duration;
import java.util.Collection;
import java.util.Map;

/**
 * The image domain in front of the public photo store (listing-publish E06-S14 spec 5.9). Its edge keeps an image after the
 * object is gone, so a removal purges the address of each key and then asks for it. A key is taken as it is, also one this
 * application would never write.
 */
public interface ImageHostPort {

    /** The most keys one purge takes. */
    int MAX_KEYS_PER_PURGE = 30;

    /** What {@link #statuses} says of an address that gave no answer. */
    int NO_ANSWER = 0;

    /**
     * Drops the addresses of the keys from the edge, in one call; it returns only when the image host said so.
     *
     * @param keys   at most {@link #MAX_KEYS_PER_PURGE}, else an {@link IllegalArgumentException}
     * @param atMost the time the caller has left, a wait for another purge included; a call never takes more than 10 seconds
     * @throws ImageHostUnavailableException anything but a clear yes: the addresses may still answer
     */
    void purge(Collection<String> keys, Duration atMost);

    /**
     * The HTTP status each address answers now, in the order of the keys, a redirect's own included; at most 10 are asked at
     * a time.
     *
     * @param atMost the time the caller has left for all of them; one address never takes more than 10 seconds
     * @return {@link #NO_ANSWER} for an address that did not answer or was not asked because the time was over
     * @throws ImageHostUnavailableException none is configured, or the thread was interrupted
     */
    Map<String, Integer> statuses(Collection<String> keys, Duration atMost);
}
