package vn.sunvibe.listing.core.infrastructure.media;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.application.shared.external.media.PublicPhotoDeletePort;
import vn.sunvibe.listing.core.application.shared.external.media.PublicPhotoPutPort;
import vn.sunvibe.listing.core.application.shared.external.media.PublicPhotoSweepPort;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.media.store.PublicMediaObjectStore;
import vn.sunvibe.media.store.StoreUnavailableException;

import java.time.Duration;
import java.util.Collection;

/**
 * The three narrow views of the public photo store (ADR-013 amendment, point 6; listing-publish E06-S14 spec 5.8) on the
 * one instance that {@code ListingPublicPhotoConfig} builds and that is no bean. Whoever needs a view asks for its port,
 * never for this class.
 */
public class PublicPhotoStoreAdapter implements PublicPhotoPutPort, PublicPhotoDeletePort, PublicPhotoSweepPort,
        AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(PublicPhotoStoreAdapter.class);
    /** What one delete takes, so a page is deleted in one call. */
    private static final int KEYS_PER_PAGE = PublicMediaObjectStore.MAX_KEYS_PER_DELETE;

    private final PublicMediaObjectStore store;

    public PublicPhotoStoreAdapter(PublicMediaObjectStore store) {
        this.store = store;
    }

    @Override
    public Outcome put(String imageId, VariantKind kind, byte[] content, Duration atMost) {
        String key = PhotoCopy.keyOf(imageId, kind);
        try {
            return switch (store.putCreateOnly(key, content, atMost)) {
                case CREATED -> Outcome.CREATED;
                case EXISTS -> Outcome.KEY_TAKEN;
            };
        } catch (StoreUnavailableException e) {
            throw new PhotoStoreUnavailableException(e);
        }
    }

    @Override
    public void delete(Collection<String> keys, Duration atMost) {
        try {
            store.delete(keys, atMost);
        } catch (StoreUnavailableException e) {
            throw new PhotoStoreUnavailableException(e);
        }
    }

    @Override
    public KeyPage list(String startAfterOrNull, Duration atMost) {
        try {
            PublicMediaObjectStore.KeyPage page = store.list(startAfterOrNull, KEYS_PER_PAGE, atMost);
            return new KeyPage(page.keys(), page.truncated());
        } catch (StoreUnavailableException e) {
            throw new PhotoStoreUnavailableException(e);
        }
    }

    /** Ends the store's client, or the local store's server, at shutdown. */
    @Override
    public void close() {
        if (store instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                log.warn("The public photo store could not be closed ({})", e.getClass().getSimpleName());
            }
        }
    }
}
