package vn.sunvibe.listing.core.domain.model.photo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import vn.sunvibe.media.common.VariantKind;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** One attempt to make a photo public: its two keys, its lease and its text (listing-publish E06-S14 spec 5.1, 5.2). */
class PhotoCopyTest {

    private static final String IMAGE = "ab".repeat(16);
    private static final String PHOTO = "01PHOTO0000000000000000001";
    private static final String LISTING = "01LISTING00000000000000001";
    private static final String TOKEN = "01TOKEN0000000000000000001";
    private static final Instant NOW = Instant.parse("2026-12-31T03:00:00Z");
    private static final Instant LEASE_END = NOW.plus(Duration.ofMinutes(2));

    @Test
    void keyOf_twoVariants_widthsOfTheSpec() {
        assertEquals(IMAGE + "/1600.jpg", PhotoCopy.keyOf(IMAGE, VariantKind.PREVIEW));
        assertEquals(IMAGE + "/400.jpg", PhotoCopy.keyOf(IMAGE, VariantKind.THUMBNAIL));
        assertEquals(List.of(IMAGE + "/1600.jpg", IMAGE + "/400.jpg"), PhotoCopy.keysOf(IMAGE));
        assertThrows(IllegalArgumentException.class, () -> PhotoCopy.keyOf(IMAGE, VariantKind.FULL));
    }

    @Test
    void imageIdOf_bothKeys_theImageId() {
        PhotoCopy.keysOf(IMAGE).forEach(key -> assertEquals(Optional.of(IMAGE), PhotoCopy.imageIdOf(key)));
    }

    /** A key belongs to a record only when it is exactly one of the two keys of that image id. */
    @ParameterizedTest
    @ValueSource(strings = {
            "", "abababababababababababababababab", "abababababababababababababababab/",
            "abababababababababababababababab/800.jpg", "abababababababababababababababab/1600.jpg ",
            "abababababababababababababababab/1600.jpg\n", "abababababababababababababababab/1600.jpeg",
            "ABABABABABABABABABABABABABABABAB/1600.jpg", "ababababababababababababababab/400.jpg",
            "x/abababababababababababababababab/400.jpg", "/abababababababababababababababab/400.jpg"})
    void imageIdOf_otherForms_empty(String key) {
        assertEquals(Optional.empty(), PhotoCopy.imageIdOf(key));
    }

    /** The lease ends at its end: from that instant on nothing may go live under it. */
    @Test
    void leaseEnded_atItsEnd_yesBeforeNo() {
        PhotoCopy claimed = copying(TOKEN, LEASE_END);

        assertFalse(claimed.leaseEnded(LEASE_END.minusNanos(1_000)));
        assertTrue(claimed.leaseEnded(LEASE_END));
        assertFalse(copying(null, null).leaseEnded(LEASE_END));
    }

    @Test
    void wasLive_liveAtDecides() {
        assertFalse(copying(TOKEN, LEASE_END).wasLive());
        assertTrue(live(PhotoCopyState.LIVE, null).wasLive());
        assertTrue(live(PhotoCopyState.REMOVING, NOW).wasLive());
    }

    /** The CHECKs of the table: a record that breaks one is no copy. */
    @Test
    void create_brokenState_refused() {
        assertAll(
                () -> refused(() -> copying(TOKEN, null)),
                () -> refused(() -> copying(null, LEASE_END)),
                () -> refused(() -> live(PhotoCopyState.LIVE, NOW)),
                () -> refused(() -> live(PhotoCopyState.COPYING, null)),
                () -> refused(() -> live(PhotoCopyState.REMOVING, null)),
                () -> refused(() -> copy("no-image-id", PhotoCopyState.COPYING, 1, null, null, null, null)),
                () -> refused(() -> copy(IMAGE, PhotoCopyState.COPYING, 0, null, null, null, null)));
    }

    /** listing-publish E06-S14 spec 5.13: neither the public name of a copy nor the worker's token is ever in a text. */
    @Test
    void toString_namesNoImageIdOrToken() {
        String text = live(PhotoCopyState.LIVE, null).toString();

        assertEquals("PhotoCopy[photoId=" + PHOTO + ", state=LIVE]", text);
    }

    private static void refused(Runnable creation) {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, creation::run);
        assertFalse(failure.getMessage().contains(IMAGE) || failure.getMessage().contains(TOKEN));
    }

    private static PhotoCopy copying(String tokenOrNull, Instant untilOrNull) {
        return copy(IMAGE, PhotoCopyState.COPYING, 1, tokenOrNull, untilOrNull, null, null);
    }

    private static PhotoCopy live(PhotoCopyState state, Instant removingAtOrNull) {
        return copy(IMAGE, state, 1, TOKEN, LEASE_END, NOW, removingAtOrNull);
    }

    private static PhotoCopy copy(String imageId, PhotoCopyState state, int attemptNo, String tokenOrNull, Instant untilOrNull,
                                  Instant liveAtOrNull, Instant removingAtOrNull) {
        return new PhotoCopy(imageId, PHOTO, LISTING, state, attemptNo, NOW, tokenOrNull, untilOrNull, liveAtOrNull,
                removingAtOrNull, null, 0);
    }
}
