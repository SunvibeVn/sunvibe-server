package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.application.shared.external.imagehost.ImageHostPort;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The image domain for the service tests (listing-publish E06-S14 spec 5.9): every address answers 404 unless a test says
 * otherwise, each call recorded with the time it was given. A call inside a transaction is refused.
 */
public class RecordingImageHostPort implements ImageHostPort {

    /** Runs as a call begins, with what is recorded of it; it may fail the call or take time. */
    public Consumer<String> before = call -> {
    };
    /** What the address of a key answers. */
    public final Map<String, Integer> answers = new HashMap<>();
    private final List<String> calls;
    private final List<Duration> given = new ArrayList<>();

    /** Records its calls in the list given, so a test sees them in order among those of other fakes. */
    public RecordingImageHostPort(List<String> calls) {
        this.calls = calls;
    }

    /** The time each call was given, in order. */
    public List<Duration> given() {
        return List.copyOf(given);
    }

    @Override
    public void purge(Collection<String> keys, Duration atMost) {
        if (keys.size() > MAX_KEYS_PER_PURGE) {
            throw new IllegalArgumentException("more keys than one purge takes");
        }
        begin("purge " + keys, atMost);
    }

    @Override
    public Map<String, Integer> statuses(Collection<String> keys, Duration atMost) {
        begin("ask " + keys, atMost);
        Map<String, Integer> statuses = new LinkedHashMap<>();
        keys.forEach(key -> statuses.put(key, answers.getOrDefault(key, 404)));
        return statuses;
    }

    private void begin(String call, Duration atMost) {
        RecordingPublicPhotoStore.refuseTransaction();
        calls.add(call);
        given.add(atMost);
        before.accept(call);
    }
}
