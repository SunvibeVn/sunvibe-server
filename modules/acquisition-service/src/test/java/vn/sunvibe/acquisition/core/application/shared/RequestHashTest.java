package vn.sunvibe.acquisition.core.application.shared;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The hash that tells whether a reused idempotency key still names the same request. */
class RequestHashTest {

    /** Text moved over the border of two values, a missing value and an empty one are different requests. */
    @Test
    void of_valuesThatOnlyLookAlikeWhenJoined_giveDifferentHashes() {
        Set<String> hashes = new HashSet<>();
        for (String hash : List.of(RequestHash.of("ab", "c"), RequestHash.of("a", "bc"), RequestHash.of("abc"),
                RequestHash.of("abc", null), RequestHash.of("abc", ""), RequestHash.of("abc", "-"),
                RequestHash.of(null, "abc"), RequestHash.of("a|1:b"), RequestHash.of("a", "b"))) {
            assertTrue(hash.matches("[0-9a-f]{64}"), hash);
            assertTrue(hashes.add(hash), "two requests share a hash");
        }
    }

    @Test
    void of_equalValues_giveTheSameHash() {
        assertEquals(RequestHash.of("lead", "Đã gọi", null), RequestHash.of("lead", "Đã gọi", null));
    }
}
