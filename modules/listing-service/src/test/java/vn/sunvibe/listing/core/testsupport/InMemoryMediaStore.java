package vn.sunvibe.listing.core.testsupport;

import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.sunvibe.media.store.MediaObjectStore;
import vn.sunvibe.media.store.StoreObjectNotFoundException;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * The listing's two private buckets in memory, with the library's contract: create-only puts, "no such key" at a read,
 * pages in key order. Each call goes into the given list as {@code store.<call> <bucket> <key>}, and says so when a
 * transaction was open; {@link #onCall} sees it first and may fail it.
 */
public final class InMemoryMediaStore implements MediaObjectStore {

    /** What the text of a call ends with when a transaction was open on its thread. */
    public static final String IN_TRANSACTION = " in a transaction";

    private final Map<Bucket, TreeMap<String, Stored>> buckets = new EnumMap<>(Bucket.class);
    private final List<String> calls;
    /** Runs at the start of every call with its text; what it throws is the call's failure. */
    public Consumer<String> onCall = call -> { };
    /** The bytes read so far from the objects that were opened. */
    public long bytesRead;
    /** Whether the connection of an opened object breaks at its first read. */
    public boolean readBreaks;

    public InMemoryMediaStore(List<String> calls) {
        this.calls = calls;
        for (Bucket bucket : Bucket.values()) {
            buckets.put(bucket, new TreeMap<>());
        }
    }

    /** An object as if written at that time, without recording a call. */
    public void stored(Bucket bucket, String key, byte[] bytes, Instant lastModified) {
        buckets.get(bucket).put(key, new Stored(bytes.clone(), lastModified));
    }

    /** The keys of the bucket, in order. */
    public List<String> keys(Bucket bucket) {
        return List.copyOf(buckets.get(bucket).keySet());
    }

    public byte[] bytes(Bucket bucket, String key) {
        return buckets.get(bucket).get(key).bytes();
    }

    @Override
    public PutOutcome putCreateOnly(Bucket bucket, String key, InputStream content, long length) {
        call("put " + bucket + " " + key);
        try {
            byte[] bytes = content.readAllBytes();
            if (bytes.length != length) {
                throw new IllegalArgumentException("the declared length is not the content's");
            }
            return buckets.get(bucket).putIfAbsent(key, new Stored(bytes, Instant.now())) == null ? PutOutcome.CREATED
                    : PutOutcome.EXISTS;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public StoredObject get(Bucket bucket, String key) {
        call("get " + bucket + " " + key);
        Stored stored = buckets.get(bucket).get(key);
        if (stored == null) {
            throw new StoreObjectNotFoundException();
        }
        return new StoredObject(new Counted(new ByteArrayInputStream(stored.bytes())), stored.bytes().length);
    }

    @Override
    public StoredObject getForServing(String key) {
        throw new UnsupportedOperationException("the listing serves no photo yet");
    }

    @Override
    public void delete(Bucket bucket, String key) {
        call("delete " + bucket + " " + key);
        buckets.get(bucket).remove(key);
    }

    @Override
    public ObjectPage list(Bucket bucket, String prefix, String startAfterOrNull, int maxKeys) {
        call("list " + bucket + " " + startAfterOrNull + " " + maxKeys);
        List<ListedObject> found = buckets.get(bucket).entrySet().stream()
                .filter(entry -> entry.getKey().startsWith(prefix))
                .filter(entry -> startAfterOrNull == null || entry.getKey().compareTo(startAfterOrNull) > 0)
                .map(entry -> new ListedObject(entry.getKey(), entry.getValue().lastModified(),
                        entry.getValue().bytes().length))
                .toList();
        return new ObjectPage(found.stream().limit(maxKeys).toList(), found.size() > maxKeys);
    }

    @Override
    public void probe(Bucket bucket) {
        throw new UnsupportedOperationException("the gate asks the scanner and the processor only");
    }

    private void call(String text) {
        record("store." + text, calls, onCall);
    }

    /** Records a client's call as this class describes it, then lets the hook see it. */
    static void record(String call, List<String> calls, Consumer<String> onCall) {
        calls.add(TransactionSynchronizationManager.isActualTransactionActive() ? call + IN_TRANSACTION : call);
        onCall.accept(call);
    }

    private record Stored(byte[] bytes, Instant lastModified) {
    }

    private final class Counted extends FilterInputStream {

        private Counted(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int read = super.read();
            bytesRead += read < 0 ? 0 : 1;
            return read;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (readBreaks) {
                throw new IOException("connection reset");
            }
            int read = super.read(buffer, offset, length);
            bytesRead += Math.max(read, 0);
            return read;
        }
    }
}
