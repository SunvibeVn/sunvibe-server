package vn.sunvibe.media.store;

import java.time.Duration;
import java.util.Collection;

/**
 * The public store while none is configured (listing-publish E06-S14 spec 5.10): every call answers unavailable. Unlike
 * {@link UnconfiguredMediaObjectStore} it lists nothing either, so nobody takes a store that is not there for an empty one.
 */
public class UnconfiguredPublicMediaObjectStore implements PublicMediaObjectStore {

    @Override
    public PutOutcome putCreateOnly(String key, byte[] content, Duration atMost) {
        throw new StoreUnavailableException(StoreUnavailableException.NOT_CONFIGURED);
    }

    @Override
    public void delete(Collection<String> keys, Duration atMost) {
        throw new StoreUnavailableException(StoreUnavailableException.NOT_CONFIGURED);
    }

    @Override
    public KeyPage list(String startAfterOrNull, int maxKeys, Duration atMost) {
        throw new StoreUnavailableException(StoreUnavailableException.NOT_CONFIGURED);
    }
}
