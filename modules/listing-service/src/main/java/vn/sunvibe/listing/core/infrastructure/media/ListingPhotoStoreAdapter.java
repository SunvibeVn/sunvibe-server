package vn.sunvibe.listing.core.infrastructure.media;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.application.shared.external.media.ListingPhotoStorePort;
import vn.sunvibe.listing.core.application.shared.external.media.OpenedPhotoVariant;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.media.store.MediaObjectStore;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.media.store.MediaObjectStore.PutOutcome;
import vn.sunvibe.media.store.MediaObjectStore.StoredObject;
import vn.sunvibe.media.store.StoreObjectNotFoundException;
import vn.sunvibe.media.store.StoreUnavailableException;

import java.io.InputStream;
import java.util.Optional;

/**
 * {@link ListingPhotoStorePort} on the listing's own store instance, which {@code ListingPhotoConfig} builds and which
 * is no bean (listing-publish E06-S11 spec 5.6). Only the quarantine bucket is written; only the media bucket is read,
 * on the connections kept for serving (E06-S13 spec 5.6). An object is created once under the source key of
 * {@link PhotoObjectKeys}: its parts are server ids and a token is used once, so a key that exists is a defect.
 */
public class ListingPhotoStoreAdapter implements ListingPhotoStorePort, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ListingPhotoStoreAdapter.class);

    private final MediaObjectStore store;

    public ListingPhotoStoreAdapter(MediaObjectStore store) {
        this.store = store;
    }

    @Override
    public String put(String photoId, String claimToken, InputStream content, long length) {
        String key = PhotoObjectKeys.source(photoId, claimToken);
        PutOutcome outcome;
        try {
            outcome = store.putCreateOnly(Bucket.QUARANTINE, key, content, length);
        } catch (StoreUnavailableException e) {
            throw new PhotoStoreUnavailableException(e);
        }
        if (outcome == PutOutcome.EXISTS) {
            log.error("The quarantine object of listing photo {} under claim {} exists already", photoId, claimToken);
            throw new IllegalStateException("a claim writes its object once");
        }
        return key;
    }

    @Override
    public void delete(String key) {
        try {
            store.delete(Bucket.QUARANTINE, key);
        } catch (StoreUnavailableException e) {
            throw new PhotoStoreUnavailableException(e);
        }
    }

    @Override
    public Optional<OpenedPhotoVariant> openVariant(String key) {
        try {
            StoredObject object = store.getForServing(key);
            return Optional.of(new OpenedPhotoVariant(object.content(), object.length(), object.abort()));
        } catch (StoreObjectNotFoundException e) {
            return Optional.empty();
        } catch (StoreUnavailableException e) {
            throw new PhotoStoreUnavailableException(e);
        }
    }

    /** Ends the store's clients at shutdown; Spring calls it because the adapter is the bean, not the store. */
    @Override
    public void close() {
        if (store instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                log.warn("The listing photo store could not be closed ({})", e.getClass().getSimpleName());
            }
        }
    }
}
