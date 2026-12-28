package vn.sunvibe.property.core.application.service.intake;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Values of one kind by their keys, each read once. The first one that is asked for and not read yet brings every key that was
 * named until then; more keys than {@link #LIMIT} are read in several calls. For one thread and one transaction.
 */
final class SetRead<K, V> {

    /** The most keys of one call, and so of one statement. */
    static final int LIMIT = 250;

    private final Function<List<K>, Map<K, V>> source;
    private final Set<K> named = new LinkedHashSet<>();
    private final Map<K, V> read = new HashMap<>();

    /** @param source the values of up to {@link #LIMIT} keys; a key it leaves out has none */
    SetRead(Function<List<K>, Map<K, V>> source) {
        this.source = source;
    }

    /** Somebody may ask for this key. */
    void name(K keyOrNull) {
        if (keyOrNull != null && !read.containsKey(keyOrNull)) {
            named.add(keyOrNull);
        }
    }

    Optional<V> find(K key) {
        if (!read.containsKey(key)) {
            named.add(key);
            readNamed();
        }
        return Optional.ofNullable(read.get(key));
    }

    /** The value of a key that must have one. */
    V get(K key) {
        return find(key).orElseThrow(() -> new IllegalStateException("A set read left out an id it was asked for."));
    }

    private void readNamed() {
        List<K> keys = List.copyOf(named);
        named.clear();
        for (int from = 0; from < keys.size(); from += LIMIT) {
            List<K> part = keys.subList(from, Math.min(from + LIMIT, keys.size()));
            Map<K, V> values = source.apply(part);
            part.forEach(key -> read.put(key, values.get(key)));
        }
    }
}
