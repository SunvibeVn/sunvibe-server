package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.application.shared.external.media.ListingPhotoStorePort;
import vn.sunvibe.listing.core.application.shared.external.media.OpenedPhotoVariant;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A store in memory with the port's contract: one object per attempt, never overwritten. Each {@code put} and
 * {@code delete} goes into the given call list; each of them, and an open, can be made to fail as a store that is down.
 */
public class RecordingListingPhotoStorePort implements ListingPhotoStorePort {

    private final List<String> calls;
    private final Map<String, byte[]> objects = new LinkedHashMap<>();
    private boolean putDown;
    private boolean deleteDown;
    private boolean everyKeyExists;
    private final List<String> opens = new ArrayList<>();
    private boolean openDown;
    private int streamsClosed;
    private int streamsAborted;

    public RecordingListingPhotoStorePort() {
        this(new ArrayList<>());
    }

    /** With a call list shared with other fakes, so a test sees the order across them. */
    public RecordingListingPhotoStorePort(List<String> calls) {
        this.calls = calls;
    }

    public RecordingListingPhotoStorePort putDown() {
        putDown = true;
        return this;
    }

    public RecordingListingPhotoStorePort deleteDown() {
        deleteDown = true;
        return this;
    }

    /** Every key a put asks for exists already: the defect of the port. */
    public RecordingListingPhotoStorePort everyKeyExists() {
        everyKeyExists = true;
        return this;
    }

    public List<String> calls() {
        return List.copyOf(calls);
    }

    /** A processed copy as if its photo's processing had written it, without recording a call. */
    public void stored(String key, byte[] bytes) {
        objects.put(key, bytes.clone());
    }

    /** Every open fails, or works again. */
    public void openDown(boolean down) {
        openDown = down;
    }

    /**
     * The keys of the copies opened or asked for, in order, each with {@link InMemoryMediaStore#IN_TRANSACTION} when a
     * transaction was open; a list of its own, so the calls the older tests compare stay as they are.
     */
    public List<String> opens() {
        return List.copyOf(opens);
    }

    /** How often a stream handed out was closed, and how often one was aborted. */
    public int streamsClosed() {
        return streamsClosed;
    }

    public int streamsAborted() {
        return streamsAborted;
    }

    /** The stored objects by key. */
    public Map<String, byte[]> objects() {
        return Map.copyOf(objects);
    }

    @Override
    public String put(String photoId, String claimToken, InputStream content, long length) {
        String key = photoId + "/" + claimToken;
        calls.add("store.put");
        if (putDown) {
            throw new PhotoStoreUnavailableException(null);
        }
        if (everyKeyExists || objects.containsKey(key)) {
            throw new IllegalStateException("a claim writes its object once");
        }
        try {
            byte[] bytes = content.readAllBytes();
            if (bytes.length != length) {
                throw new IllegalArgumentException("the declared length is not the content's");
            }
            objects.put(key, bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return key;
    }

    @Override
    public void delete(String key) {
        calls.add("store.delete " + key);
        if (deleteDown) {
            throw new PhotoStoreUnavailableException(null);
        }
        objects.remove(key);
    }

    @Override
    public Optional<OpenedPhotoVariant> openVariant(String key) {
        InMemoryMediaStore.record(key, opens, call -> { });
        if (openDown) {
            throw new PhotoStoreUnavailableException(null);
        }
        return Optional.ofNullable(objects.get(key)).map(bytes -> new OpenedPhotoVariant(
                new ByteArrayInputStream(bytes) {
                    @Override
                    public void close() {
                        streamsClosed++;
                    }
                }, bytes.length, () -> streamsAborted++));
    }
}
