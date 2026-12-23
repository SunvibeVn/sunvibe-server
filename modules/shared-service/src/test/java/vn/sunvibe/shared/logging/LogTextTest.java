package vn.sunvibe.shared.logging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class LogTextTest {

    @Test
    void shortValue_staysAsItIs() {
        assertEquals("/api/v1/tin-đăng/%0A", LogText.of("/api/v1/tin-đăng/%0A"));
        assertEquals("x".repeat(200), LogText.of("x".repeat(200)));
        assertEquals("", LogText.of(""));
        assertNull(LogText.of(null));
    }

    @Test
    void longValue_isCut() {
        assertEquals("x".repeat(200) + "...", LogText.of("x".repeat(201)));
        assertEquals("x".repeat(200) + "...", LogText.of("x".repeat(100_000)));
    }

    /** CR, LF, tab, NUL, NEL, the Unicode line and paragraph separators, a right-to-left override. */
    @Test
    void unsafeCharacters_areReplaced() {
        assertEquals("a??b?c?d?e?f?g?h",
                LogText.of("a\r\nb\tc\u0000d\u0085e\u2028f\u2029g\u202Eh"));
        assertEquals("?".repeat(200) + "...", LogText.of("\n".repeat(300)));
    }
}
