package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.application.shared.external.media.ListingPhotoStorePort;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A store in memory with the port's contract: one object per attempt, never overwritten. Each {@code put} and
 * {@code delete} goes into the given call list; either can be made to fail as a store that is down.
 */
public class RecordingListingPhotoStorePort implements ListingPhotoStorePort {

    private final List<String> calls;
    private final Map<String, byte[]> objects = new LinkedHashMap<>();
    private boolean putDown;
    private boolean deleteDown;
    private boolean everyKeyExists;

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
}
