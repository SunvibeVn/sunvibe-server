package vn.sunvibe.listing.core.domain.model.photo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import vn.sunvibe.media.common.VariantKind;

import java.time.Instant;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** One processed copy of a photo (listing-publish E06-S12 spec 5.1): the bounds of its table, and nothing for a log. */
class ListingPhotoVariantTest {

    private static final Instant NOW = Instant.parse("2026-12-21T03:00:00Z");
    private static final String SHA = "a".repeat(64);
    private static final String VERSION = "dev-8.17.2";

    static Stream<Arguments> brokenFields() {
        return Stream.of(
                Arguments.of("no kind", null, 1, SHA, 1L, 1, 1, VERSION, NOW),
                Arguments.of("attempt 0", VariantKind.FULL, 0, SHA, 1L, 1, 1, VERSION, NOW),
                Arguments.of("upper-case hash", VariantKind.FULL, 1, "A".repeat(64), 1L, 1, 1, VERSION, NOW),
                Arguments.of("no hash", VariantKind.FULL, 1, null, 1L, 1, 1, VERSION, NOW),
                Arguments.of("no byte", VariantKind.FULL, 1, SHA, 0L, 1, 1, VERSION, NOW),
                Arguments.of("over 12 MiB", VariantKind.FULL, 1, SHA, 12_582_913L, 1, 1, VERSION, NOW),
                Arguments.of("over 2 MiB", VariantKind.PREVIEW, 1, SHA, 2_097_153L, 1, 1, VERSION, NOW),
                Arguments.of("over 256 KiB", VariantKind.THUMBNAIL, 1, SHA, 262_145L, 1, 1, VERSION, NOW),
                Arguments.of("width 0", VariantKind.FULL, 1, SHA, 1L, 0, 1, VERSION, NOW),
                Arguments.of("height 0", VariantKind.FULL, 1, SHA, 1L, 1, 0, VERSION, NOW),
                Arguments.of("no processor version", VariantKind.FULL, 1, SHA, 1L, 1, 1, " ", NOW),
                Arguments.of("no time", VariantKind.FULL, 1, SHA, 1L, 1, 1, VERSION, null));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("brokenFields")
    void create_brokenField_refused(String broken, VariantKind kind, int attempt, String sha256, long sizeBytes,
                                    int width, int height, String processorVersion, Instant createdAt) {
        assertThrows(IllegalArgumentException.class, () -> new ListingPhotoVariant(kind, attempt, sha256, sizeBytes,
                width, height, processorVersion, createdAt), broken);
    }

    @Test
    void create_largestOfEachKind_accepted() {
        for (VariantKind kind : VariantKind.values()) {
            assertDoesNotThrow(() -> new ListingPhotoVariant(kind, 1, SHA, kind.maxBytes(), 4_096, 3_072, VERSION, NOW));
        }
    }

    /** A hash never reaches a log through this text. */
    @Test
    void toString_hidesHash() {
        assertFalse(new ListingPhotoVariant(VariantKind.FULL, 1, SHA, 1L, 1, 1, VERSION, NOW).toString().contains(SHA));
    }
}
