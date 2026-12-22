package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.domain.repository.ListingPhotoReadCountDomainRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The counts of the photo reads in memory, with the conditions of the adapter's statements. Each call goes into the given
 * list as {@code readCounts.<call>}, and says so when a transaction was open, as {@link InMemoryMediaStore} records the
 * store's; {@link #onCall} sees it first and may fail it.
 */
public final class InMemoryListingPhotoReadCountRepository implements ListingPhotoReadCountDomainRepository {

    private final List<String> calls;
    private final Map<Key, Integer> reads = new HashMap<>();
    private final Set<Key> refused = new HashSet<>();
    /** Runs at the start of every call with its text; what it throws is the call's failure. */
    public Consumer<String> onCall = call -> { };

    public InMemoryListingPhotoReadCountRepository() {
        this(new ArrayList<>());
    }

    public InMemoryListingPhotoReadCountRepository(List<String> calls) {
        this.calls = calls;
    }

    /** The reads counted for the user, the kind and the hour, without recording a call. */
    public int reads(String userId, String kind, Instant hourStart) {
        return reads.getOrDefault(new Key(userId, kind, hourStart), 0);
    }

    /** Sets a count as if earlier reads had made it, without recording a call. */
    public void put(String userId, String kind, Instant hourStart, int count) {
        reads.put(new Key(userId, kind, hourStart), count);
    }

    public List<String> calls() {
        return List.copyOf(calls);
    }

    @Override
    public boolean count(String userId, String kind, Instant hourStart, int limit) {
        call("count " + kind + " " + limit);
        if (reads(userId, kind, hourStart) >= limit) {
            return false;
        }
        reads.merge(new Key(userId, kind, hourStart), 1, Integer::sum);
        return true;
    }

    @Override
    public boolean markRefused(String userId, String kind, Instant hourStart, Instant now) {
        call("markRefused " + kind);
        Key key = new Key(userId, kind, hourStart);
        return reads.containsKey(key) && refused.add(key);
    }

    @Override
    public int purgeBefore(Instant hourStart) {
        call("purgeBefore " + hourStart);
        int before = reads.size();
        reads.keySet().removeIf(key -> key.hourStart().isBefore(hourStart));
        refused.removeIf(key -> key.hourStart().isBefore(hourStart));
        return before - reads.size();
    }

    private void call(String text) {
        InMemoryMediaStore.record("readCounts." + text, calls, onCall);
    }

    private record Key(String userId, String kind, Instant hourStart) {
    }
}
