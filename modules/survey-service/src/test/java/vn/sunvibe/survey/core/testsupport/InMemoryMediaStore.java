package vn.sunvibe.survey.core.testsupport;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import vn.sunvibe.media.store.MediaObjectStore;
import vn.sunvibe.media.store.StoreObjectNotFoundException;
import vn.sunvibe.media.store.StoreUnavailableException;

/** The private object store in memory: create-only puts, deletes recorded, a switch to fail puts like a 5xx. */
public final class InMemoryMediaStore implements MediaObjectStore {

    public final Map<String, byte[]> objects = new LinkedHashMap<>();
    public final List<String> deleted = new ArrayList<>();
    public boolean failPuts;
    /** Listings fail like a store that does not answer. */
    public boolean failLists;
    /** When at least 0, listings of the media bucket answer this many pages, then fail like a store that stops answering. */
    public int mediaPagesBeforeListFailure = -1;
    /** The last-modified time of an object by its path, as a listing gives it; none unless a test sets one. */
    private final Map<String, Instant> lastModified = new LinkedHashMap<>();
    /** Deletes fail like a store that answers a server error. */
    public boolean failDeletes;
    /** Opening an object fails like a store that does not answer. */
    public boolean failGets;
    /** An opened object fails when it is read, like a connection the store drops. */
    public boolean breakReads;
    /** Runs while a broken read is blocked, before it fails. */
    public Runnable duringRead = () -> { };
    /** Runs at the start of every listing, so a test can act while a job is between its claim and its answer. */
    public Runnable beforeList = () -> { };
    /** Probes fail like a store that does not answer (spec A-18). */
    public volatile boolean failProbe;
    /** The buckets probed, in order. */
    public final List<Bucket> probes = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<String> journal;

    public InMemoryMediaStore(List<String> journal) {
        this.journal = journal;
    }

    private static String path(Bucket bucket, String key) {
        return bucket + ":" + key;
    }

    /** Stores one byte under the key, last modified at the time. */
    public void putAged(Bucket bucket, String key, Instant modifiedAt) {
        objects.put(path(bucket, key), new byte[] {1});
        lastModified.put(path(bucket, key), modifiedAt);
    }

    public boolean holds(Bucket bucket, String key) {
        return objects.containsKey(path(bucket, key));
    }

    @Override
    public PutOutcome putCreateOnly(Bucket bucket, String key, InputStream content, long length) {
        journal.add("store:put");
        if (failPuts) {
            throw new StoreUnavailableException("STORE_5XX");
        }
        if (objects.containsKey(path(bucket, key))) {
            return PutOutcome.EXISTS;
        }
        try {
            byte[] bytes = content.readAllBytes();
            if (bytes.length != length) {
                throw new IllegalStateException("put of " + bytes.length + " bytes declared " + length);
            }
            objects.put(path(bucket, key), bytes);
        } catch (IOException e) {
            // as the S3 adapter does: a body that cannot be read ends the call
            throw new StoreUnavailableException(StoreUnavailableException.CONNECTION);
        }
        return PutOutcome.CREATED;
    }

    @Override
    public StoredObject get(Bucket bucket, String key) {
        if (failGets) {
            throw new StoreUnavailableException("STORE_TIMEOUT");
        }
        byte[] bytes = objects.get(path(bucket, key));
        if (bytes == null) {
            throw new StoreObjectNotFoundException();
        }
        if (breakReads) {
            return new StoredObject(new InputStream() {
                @Override
                public int read() throws IOException {
                    duringRead.run();
                    throw new IOException("connection reset");
                }
            }, bytes.length);
        }
        return new StoredObject(new ByteArrayInputStream(bytes), bytes.length);
    }

    @Override
    public StoredObject getForServing(String key) {
        return get(Bucket.MEDIA, key);
    }

    @Override
    public void delete(Bucket bucket, String key) {
        journal.add("store:delete");
        if (failDeletes) {
            throw new StoreUnavailableException("STORE_5XX");
        }
        deleted.add(path(bucket, key));
        objects.remove(path(bucket, key));
    }

    @Override
    public ObjectPage list(Bucket bucket, String prefix, String startAfterOrNull, int maxKeys) {
        beforeList.run();
        if (failLists) {
            throw new StoreUnavailableException("STORE_5XX");
        }
        if (bucket == Bucket.MEDIA && mediaPagesBeforeListFailure >= 0 && mediaPagesBeforeListFailure-- == 0) {
            throw new StoreUnavailableException("STORE_5XX");
        }
        String start = path(bucket, prefix);
        List<String> keys = objects.keySet().stream().filter(path -> path.startsWith(start))
                .map(path -> path.substring(path.indexOf(':') + 1))
                .filter(key -> startAfterOrNull == null || key.compareTo(startAfterOrNull) > 0).sorted().toList();
        List<ListedObject> page = keys.stream().limit(maxKeys).map(key -> new ListedObject(key,
                lastModified.get(path(bucket, key)), objects.get(path(bucket, key)).length)).toList();
        return new ObjectPage(page, keys.size() > maxKeys);
    }

    @Override
    public void probe(Bucket bucket) {
        probes.add(bucket);
        if (failProbe) {
            throw new StoreUnavailableException("STORE_TIMEOUT");
        }
    }
}
