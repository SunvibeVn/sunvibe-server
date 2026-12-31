package vn.sunvibe.listing.core.infrastructure.media;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.testsupport.PhotoFixtures;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.media.store.LocalMediaObjectStore;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.media.store.UnconfiguredMediaObjectStore;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The private file a public copy is made of, read whole (listing-publish E06-S14 spec 5.4, 5.8), on a real local store.
 * Its deadline against a body that drips is held by {@code S3MediaObjectStoreDeadlineTest} in {@code app}.
 */
class PhotoVariantReadAdapterTest {

    private static final String PHOTO = PhotoFixtures.photoId(1);
    private static final Duration DEADLINE = Duration.ofSeconds(10);
    private static final byte[] BYTES = "processed photo".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path temp;

    private final AtomicInteger aborted = new AtomicInteger();
    private final AtomicInteger closed = new AtomicInteger();

    @Test
    void read_keyOfTheRow_mediaBucketOnly() {
        LocalMediaObjectStore store = store();
        put(store, Bucket.MEDIA, PHOTO + "/2/PREVIEW", BYTES);
        put(store, Bucket.MEDIA, PHOTO + "/2/THUMBNAIL", new byte[] {1});
        put(store, Bucket.QUARANTINE, PHOTO + "/3/PREVIEW", BYTES);
        PhotoVariantReadAdapter reader = new PhotoVariantReadAdapter(store, DEADLINE);

        assertArrayEquals(BYTES, reader.read(PHOTO, 2, VariantKind.PREVIEW, BYTES.length).orElseThrow());
        assertArrayEquals(new byte[] {1}, reader.read(PHOTO, 2, VariantKind.THUMBNAIL, 1).orElseThrow());
        assertEquals(Optional.empty(), reader.read(PHOTO, 3, VariantKind.PREVIEW, BYTES.length));
        assertEquals(2, closed.get());
        assertEquals(0, aborted.get(), "a file read to its end gives its connection back");
    }

    /** One byte more shows that the file is not the one of the row; the rest of it is never read. */
    @Test
    void read_longerObject_oneByteMoreThanTheRow() {
        LocalMediaObjectStore store = store();
        put(store, Bucket.MEDIA, PHOTO + "/1/PREVIEW", BYTES);

        byte[] read = new PhotoVariantReadAdapter(store, DEADLINE).read(PHOTO, 1, VariantKind.PREVIEW, 4).orElseThrow();

        assertEquals(5, read.length);
        assertEquals(1, aborted.get(), "a close would read the rest");
    }

    @Test
    void read_missing_empty() {
        assertEquals(Optional.empty(), new PhotoVariantReadAdapter(store(), DEADLINE).read(PHOTO, 1,
                VariantKind.THUMBNAIL, 3));
    }

    /** ADR-013 amendment, point 2: the full size is never read for a public copy. */
    @Test
    void read_full_refused() {
        LocalMediaObjectStore store = store();
        put(store, Bucket.MEDIA, PHOTO + "/1/FULL", BYTES);

        assertThrows(IllegalArgumentException.class,
                () -> new PhotoVariantReadAdapter(store, DEADLINE).read(PHOTO, 1, VariantKind.FULL, BYTES.length));
    }

    @Test
    void read_storeFailsOrBodyBreaks_unavailable() {
        PhotoStoreUnavailableException down = assertThrows(PhotoStoreUnavailableException.class,
                () -> new PhotoVariantReadAdapter(new UnconfiguredMediaObjectStore(), DEADLINE).read(PHOTO, 1,
                        VariantKind.PREVIEW, 3));
        assertFalse(down.getMessage().contains(PHOTO));

        for (Exception failure : new Exception[] {new IOException(PHOTO), new IllegalStateException(PHOTO)}) {
            PhotoStoreUnavailableException broken = assertThrows(PhotoStoreUnavailableException.class,
                    () -> new PhotoVariantReadAdapter(breaking(failure), DEADLINE).read(PHOTO, 1, VariantKind.PREVIEW, 3));
            assertNull(broken.getCause(), "what a client says about a stream may hold its address");
        }
        assertEquals(2, aborted.get());
    }

    /** The store of this test, which counts how its objects end. */
    private LocalMediaObjectStore store() {
        return new LocalMediaObjectStore(temp) {
            @Override
            public StoredObject get(Bucket bucket, String key) {
                StoredObject object = super.get(bucket, key);
                InputStream counted = new FilterInputStream(object.content()) {
                    @Override
                    public void close() throws IOException {
                        closed.incrementAndGet();
                        super.close();
                    }
                };
                return new StoredObject(counted, object.length(), () -> {
                    aborted.incrementAndGet();
                    object.abort().run();
                });
            }
        };
    }

    private LocalMediaObjectStore breaking(Exception failure) {
        return new LocalMediaObjectStore(temp) {
            @Override
            public StoredObject get(Bucket bucket, String key) {
                return new StoredObject(new InputStream() {
                    @Override
                    public int read() throws IOException {
                        if (failure instanceof IOException broken) {
                            throw broken;
                        }
                        throw (RuntimeException) failure;
                    }
                }, 3, aborted::incrementAndGet);
            }
        };
    }

    private static void put(LocalMediaObjectStore store, Bucket bucket, String key, byte[] content) {
        store.putCreateOnly(bucket, key, new ByteArrayInputStream(content), content.length);
    }
}
