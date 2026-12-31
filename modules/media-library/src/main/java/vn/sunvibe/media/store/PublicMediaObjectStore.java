package vn.sunvibe.media.store;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The store of the public copies of listing photos (ADR-013 amendment, point 6; listing-publish E06-S14 spec 5.8). It is a
 * type of its own, not a {@link MediaObjectStore}: it has no quarantine and no probe that writes objects, so code that is
 * given a private store can never publish. A key is written once; a write sets the two headers below and no other metadata.
 *
 * <p>Each call takes the time its caller has left and uses the smaller of it and {@link #MAX_CALL}. A failure is a
 * {@link StoreUnavailableException} with a code; nothing is retried here, and a key is never part of a message.
 */
public interface PublicMediaObjectStore {

    /** The longest any call may take, its whole answer included. */
    Duration MAX_CALL = Duration.ofSeconds(10);
    /** The most keys one delete takes. */
    int MAX_KEYS_PER_DELETE = 1000;
    String CONTENT_TYPE = "image/jpeg";
    /** An image id is never used again, so what is stored under it never changes. */
    String CACHE_CONTROL = "public, max-age=31536000, immutable";
    /** The only keys that are written: a random image id and the width of the variant. */
    Pattern WRITTEN_KEY = Pattern.compile("^[0-9a-f]{32}/(1600|400)\\.jpg$");

    /** The answer of a create-only put. */
    enum PutOutcome {
        /** The key did not exist and now holds the bytes. */
        CREATED,
        /** The key exists; nothing was written. */
        EXISTS
    }

    /** One page of a listing in key order; {@code truncated} when more keys follow the last one. */
    record KeyPage(List<String> keys, boolean truncated) {

        public KeyPage {
            keys = List.copyOf(keys);
        }

        /** A key is the address of an image: print only how many there are. */
        @Override
        public String toString() {
            return "KeyPage[" + keys.size() + " keys]";
        }
    }

    /**
     * Writes the bytes under a key that does not exist yet.
     *
     * @throws IllegalArgumentException for a key of another form than {@link #WRITTEN_KEY}
     */
    PutOutcome putCreateOnly(String key, byte[] content, Duration atMost);

    /**
     * Deletes the keys in one call, whatever their form, so that an object somebody else put there can go too. A missing key
     * is no error; one key that could not be deleted fails the call.
     *
     * @param keys at most {@link #MAX_KEYS_PER_DELETE}
     */
    void delete(Collection<String> keys, Duration atMost);

    /** One page of the keys after {@code startAfterOrNull}, whatever their form. */
    KeyPage list(String startAfterOrNull, int maxKeys, Duration atMost);

    /** @throws IllegalArgumentException for a key this slice never writes; the message does not hold it */
    static void requireWrittenKey(String key) {
        if (!WRITTEN_KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Not the key of a public copy.");
        }
    }

    /** @throws IllegalArgumentException for more keys than one delete takes */
    static void requireOneDelete(Collection<String> keys) {
        if (keys.size() > MAX_KEYS_PER_DELETE) {
            throw new IllegalArgumentException("Too many keys for one delete.");
        }
    }
}
