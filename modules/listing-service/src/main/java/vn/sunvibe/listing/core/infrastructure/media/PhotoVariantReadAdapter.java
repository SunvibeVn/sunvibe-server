package vn.sunvibe.listing.core.infrastructure.media;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoVariantReadPort;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.media.common.WriteDeadline;
import vn.sunvibe.media.store.MediaObjectStore;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.media.store.MediaObjectStore.StoredObject;
import vn.sunvibe.media.store.StoreObjectNotFoundException;
import vn.sunvibe.media.store.StoreUnavailableException;

import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * {@link PhotoVariantReadPort} on a store instance of its own, which {@code ListingPublicPhotoConfig} builds and which is
 * no bean (listing-publish E06-S14 spec 5.8). Only the media bucket is read. The call and the body share one deadline: when
 * it is over, the object is aborted. A close would first read what is left, so against a body that drips it would wait as
 * long as the read it should end.
 */
public class PhotoVariantReadAdapter implements PhotoVariantReadPort, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(PhotoVariantReadAdapter.class);

    private final MediaObjectStore store;
    private final Duration deadline;

    public PhotoVariantReadAdapter(MediaObjectStore store, Duration deadline) {
        this.store = store;
        this.deadline = deadline;
    }

    @Override
    public Optional<byte[]> read(String photoId, int attempt, VariantKind kind, long sizeBytes) {
        if (kind == VariantKind.FULL) {
            throw new IllegalArgumentException("the full size of a photo has no public copy");
        }
        long startedAt = System.nanoTime();
        StoredObject object;
        try {
            object = store.get(Bucket.MEDIA, PhotoObjectKeys.variant(photoId, attempt, kind));
        } catch (StoreObjectNotFoundException e) {
            return Optional.empty();
        } catch (StoreUnavailableException e) {
            throw new PhotoStoreUnavailableException(e);
        }
        return Optional.of(body(object, Math.toIntExact(sizeBytes + 1),
                deadline.minusNanos(System.nanoTime() - startedAt)));
    }

    /**
     * What a client says about a broken stream can hold its address, so no cause is passed on. A read that the abort ended
     * is a failure even when the stream looks finished: a body cut short must not be taken for another file.
     */
    private static byte[] body(StoredObject object, int atMostBytes, Duration left) {
        AtomicBoolean timeOver = new AtomicBoolean();
        byte[] content = null;
        try (WriteDeadline ignored = WriteDeadline.arm(() -> {
            timeOver.set(true);
            object.abort().run();
        }, left)) {
            content = object.content().readNBytes(atMostBytes);
        } catch (IOException | RuntimeException e) {
            throw new PhotoStoreUnavailableException(null);
        } finally {
            release(object, content != null && content.length < atMostBytes);
        }
        if (timeOver.get()) {
            throw new PhotoStoreUnavailableException(null);
        }
        return content;
    }

    /** A stream read to its end gives its connection back; any other one is dropped. */
    private static void release(StoredObject object, boolean readToItsEnd) {
        if (!readToItsEnd) {
            object.abort().run();
            return;
        }
        try {
            object.close();
        } catch (IOException e) {
            log.debug("A photo's file was read, but its stream did not close ({})", e.getClass().getSimpleName());
        }
    }

    /** Ends the store's client at shutdown; Spring calls it because the adapter is the bean, not the store. */
    @Override
    public void close() {
        if (store instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                log.warn("The store the public photo copies are read from could not be closed ({})",
                        e.getClass().getSimpleName());
            }
        }
    }
}
