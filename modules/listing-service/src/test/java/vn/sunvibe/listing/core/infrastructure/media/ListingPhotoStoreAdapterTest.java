package vn.sunvibe.listing.core.infrastructure.media;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.sunvibe.listing.core.application.shared.external.media.OpenedPhotoVariant;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.media.store.LocalMediaObjectStore;
import vn.sunvibe.media.store.MediaObjectStore;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.media.store.StoreObjectNotFoundException;
import vn.sunvibe.media.store.StoreUnavailableException;
import vn.sunvibe.media.store.UnconfiguredMediaObjectStore;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The listing's quarantine behind its port (listing-publish E06-S11 spec 5.6): one create-only object per attempt at
 * {@code <photoId>/<claimToken>}, on a real local store; a key that exists already is a defect that overwrites nothing.
 * And the opening of a processed copy (E06-S13 spec 5.6): its stream, or nothing, or a store that does not answer.
 */
class ListingPhotoStoreAdapterTest {

    private static final String PHOTO = "01PHOTO0000000000000000001";
    private static final String TOKEN = "01TOKEN0000000000000000001";
    private static final String COPY = PHOTO + "/1/PREVIEW";
    private static final byte[] BYTES = "raw photo bytes".getBytes(StandardCharsets.UTF_8);
    private static final byte[] OTHER = "other".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path temp;

    @Test
    void put_newKey_createOnlyUnderPhotoAndToken() throws Exception {
        MediaObjectStore store = new LocalMediaObjectStore(temp);

        String key = put(new ListingPhotoStoreAdapter(store), BYTES);

        assertEquals(PHOTO + "/" + TOKEN, key);
        assertArrayEquals(BYTES, read(store, key));
        assertEquals(List.of(), store.list(Bucket.MEDIA, "", null, 10).objects());
    }

    @Test
    void put_existingKey_defectNotOverwritten() throws Exception {
        MediaObjectStore store = new LocalMediaObjectStore(temp);
        ListingPhotoStoreAdapter adapter = new ListingPhotoStoreAdapter(store);
        String key = put(adapter, BYTES);

        assertThrows(IllegalStateException.class, () -> put(adapter, OTHER));

        assertArrayEquals(BYTES, read(store, key));
    }

    @Test
    void put_storeDown_unavailable() {
        ListingPhotoStoreAdapter adapter = new ListingPhotoStoreAdapter(new UnconfiguredMediaObjectStore());

        PhotoStoreUnavailableException refused = assertThrows(PhotoStoreUnavailableException.class,
                () -> put(adapter, BYTES));

        assertFalse(refused.getMessage().contains(PHOTO), "no key in the message");
        assertEquals(StoreUnavailableException.class, refused.getCause().getClass());
        assertThrows(PhotoStoreUnavailableException.class, () -> adapter.delete(PHOTO + "/" + TOKEN));
    }

    @Test
    void delete_attemptObject_gone() {
        MediaObjectStore store = new LocalMediaObjectStore(temp);
        ListingPhotoStoreAdapter adapter = new ListingPhotoStoreAdapter(store);
        String key = put(adapter, BYTES);

        adapter.delete(key);

        assertThrows(StoreObjectNotFoundException.class, () -> store.get(Bucket.QUARANTINE, key));
    }

    /** E06-S13 spec 5.6: a processed copy lies in the media bucket; the same key in the quarantine is not one. */
    @Test
    void openVariant_storedObject_streamAndLength() throws Exception {
        LocalMediaObjectStore real = new LocalMediaObjectStore(temp);
        real.putCreateOnly(Bucket.MEDIA, COPY, new ByteArrayInputStream(BYTES), BYTES.length);
        real.putCreateOnly(Bucket.QUARANTINE, COPY, new ByteArrayInputStream(OTHER), OTHER.length);
        AtomicInteger aborted = new AtomicInteger();
        MediaObjectStore store = new LocalMediaObjectStore(temp) {
            @Override
            public StoredObject getForServing(String key) {
                StoredObject object = super.getForServing(key);
                return new StoredObject(object.content(), object.length(), aborted::incrementAndGet);
            }
        };

        OpenedPhotoVariant opened = new ListingPhotoStoreAdapter(store).openVariant(COPY).orElseThrow();

        try (InputStream content = opened.content()) {
            assertEquals(BYTES.length, opened.length());
            assertArrayEquals(BYTES, content.readAllBytes());
        }
        assertEquals(0, aborted.get());
        opened.abort().run();
        assertEquals(1, aborted.get(), "the abort is the store's own");
    }

    @Test
    void openVariant_missingObject_empty() {
        MediaObjectStore store = new LocalMediaObjectStore(temp);

        assertEquals(Optional.empty(), new ListingPhotoStoreAdapter(store).openVariant(COPY));
    }

    @Test
    void openVariant_storeSilent_storeUnavailable() {
        ListingPhotoStoreAdapter adapter = new ListingPhotoStoreAdapter(new UnconfiguredMediaObjectStore());

        PhotoStoreUnavailableException refused = assertThrows(PhotoStoreUnavailableException.class,
                () -> adapter.openVariant(COPY));

        assertFalse(refused.getMessage().contains(PHOTO), "no key in the message");
        assertEquals(StoreUnavailableException.class, refused.getCause().getClass());
    }

    /** The store is no bean, so the adapter ends its clients at shutdown; a store without any is left alone. */
    @Test
    void close_storeWithClients_closed() {
        AtomicInteger closed = new AtomicInteger();
        class ClosableStore extends UnconfiguredMediaObjectStore implements AutoCloseable {
            @Override
            public void close() {
                closed.incrementAndGet();
            }
        }

        new ListingPhotoStoreAdapter(new ClosableStore()).close();
        new ListingPhotoStoreAdapter(new UnconfiguredMediaObjectStore()).close();

        assertTrue(closed.get() == 1);
    }

    private static String put(ListingPhotoStoreAdapter adapter, byte[] bytes) {
        return adapter.put(PHOTO, TOKEN, new ByteArrayInputStream(bytes), bytes.length);
    }

    private static byte[] read(MediaObjectStore store, String key) throws Exception {
        try (MediaObjectStore.StoredObject object = store.get(Bucket.QUARANTINE, key)) {
            return object.content().readAllBytes();
        }
    }
}
