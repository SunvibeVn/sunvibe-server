package vn.sunvibe.property.core.application.service.intake;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SetReadTest {

    private final List<List<String>> calls = new ArrayList<>();

    /** Every key but "none" has a value. */
    private final SetRead<String, String> read = new SetRead<>(keys -> {
        calls.add(List.copyOf(keys));
        return keys.stream().filter(key -> !key.equals("none")).collect(Collectors.toMap(Function.identity(), key -> "value " + key));
    });

    @Test
    void find_named_oneCallForAll() {
        List.of("a", "b", "a").forEach(read::name);
        read.name(null);
        assertEquals(List.of(), calls, "a name reads nothing");

        assertEquals(Optional.of("value b"), read.find("b"));
        assertEquals("value a", read.get("a"));
        read.name("a");
        assertEquals("value b", read.get("b"));

        assertEquals(List.of(List.of("a", "b")), calls);
    }

    @Test
    void find_notNamed_readWithWhatWasNamedSince() {
        read.get("a");
        read.name("b");

        assertEquals("value c", read.get("c"));
        assertEquals("value b", read.get("b"));

        assertEquals(List.of(List.of("a"), List.of("b", "c")), calls);
    }

    @Test
    void find_noValue_askedOnce() {
        assertEquals(Optional.empty(), read.find("none"));
        assertEquals(Optional.empty(), read.find("none"));
        assertThrows(IllegalStateException.class, () -> read.get("none"));

        assertEquals(List.of(List.of("none")), calls);
    }

    @Test
    void find_moreThanTheLimit_severalCalls() {
        List<String> keys = IntStream.rangeClosed(1, 2 * SetRead.LIMIT + 1).mapToObj(String::valueOf).toList();
        keys.forEach(read::name);

        Map<String, String> found = keys.stream().collect(Collectors.toMap(Function.identity(), read::get));

        assertEquals(keys.size(), found.size());
        assertEquals("value 501", found.get("501"));
        assertEquals(List.of(250, 250, 1), calls.stream().map(List::size).toList());
        assertEquals(keys, calls.stream().flatMap(List::stream).toList());
    }
}
