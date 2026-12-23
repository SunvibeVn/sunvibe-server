package vn.sunvibe.listing.core.domain.model.photo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import vn.sunvibe.media.common.MediaStatusReason;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The photo aggregate (listing-publish E06-S11 spec 3.5, 5.1; E06-S12 spec 5.1): what it holds, when it is live, which
 * claim, receipt and release it takes, and how its processing ends.
 */
class ListingPhotoTest {

    private static final Instant NOW = Instant.parse("2026-12-21T03:00:00Z");
    private static final Instant DEADLINE = NOW.plus(Duration.ofMinutes(60));
    private static final Duration TICK = Duration.ofNanos(1_000);
    private static final String PHOTO_ID = "01JF0000000000000000000001";
    private static final String LISTING_ID = "01JF0000000000000000000002";
    private static final String KEY = "01JF0000000000000000000003";
    private static final String TOKEN = "01JF0000000000000000000004";
    private static final String OTHER_TOKEN = "01JF0000000000000000000005";
    private static final String QUARANTINE_KEY = PHOTO_ID + "/" + TOKEN;
    private static final LocalDate CAPTURED = LocalDate.of(2026, 12, 20);
    private static final String SHA = "a".repeat(64);
    private static final List<PhotoStatus> FINISHED = List.of(PhotoStatus.READY, PhotoStatus.REJECTED,
            PhotoStatus.FAILED);

    @Test
    void create_validRecord_awaitingContentDeadlineSixtyMinutes() {
        ListingPhoto photo = photo();

        assertAll(
                () -> assertEquals(PHOTO_ID, photo.id()),
                () -> assertEquals(LISTING_ID, photo.listingId()),
                () -> assertEquals("sale-1", photo.uploadedBy()),
                () -> assertEquals(KEY, photo.uploadKey()),
                () -> assertEquals("staff-1", photo.photographerId()),
                () -> assertEquals(CAPTURED, photo.capturedOn()),
                () -> assertEquals(SpaceLabel.BEDROOM, photo.spaceLabel()),
                () -> assertEquals("Phòng ngủ", photo.captionOrNull()),
                () -> assertTrue(photo.takenAtUnit() && photo.unitUnoccupied() && photo.takenWhilePermitted()),
                () -> assertEquals(1_024L, photo.sizeBytes()),
                () -> assertEquals(SHA, photo.contentSha256()),
                () -> assertEquals(PhotoStatus.AWAITING_CONTENT, photo.status()),
                () -> assertEquals(NOW, photo.createdAt()),
                () -> assertEquals(DEADLINE, photo.uploadDeadline()),
                () -> assertNull(photo.claimTokenOrNull()),
                () -> assertNull(photo.claimedUntilOrNull()),
                () -> assertNull(photo.receivedAtOrNull()),
                () -> assertNull(photo.quarantineKeyOrNull()));
    }

    static Stream<Arguments> brokenInvariants() {
        return Stream.of(
                Arguments.of("a statement is false", SpaceLabel.BEDROOM, null, false, true, true, 1L, SHA),
                Arguments.of("a statement is false", SpaceLabel.BEDROOM, null, true, false, true, 1L, SHA),
                Arguments.of("a statement is false", SpaceLabel.BEDROOM, null, true, true, false, 1L, SHA),
                Arguments.of("no byte", SpaceLabel.BEDROOM, null, true, true, true, 0L, SHA),
                Arguments.of("over 20 MiB", SpaceLabel.BEDROOM, null, true, true, true, 20_971_521L, SHA),
                Arguments.of("upper-case hash", SpaceLabel.BEDROOM, null, true, true, true, 1L, "A".repeat(64)),
                Arguments.of("short hash", SpaceLabel.BEDROOM, null, true, true, true, 1L, "a".repeat(63)),
                Arguments.of("no hash", SpaceLabel.BEDROOM, null, true, true, true, 1L, null),
                Arguments.of("empty caption", SpaceLabel.BEDROOM, "", true, true, true, 1L, SHA),
                Arguments.of("caption of 101 code points", SpaceLabel.BEDROOM, "x".repeat(101), true, true, true, 1L,
                        SHA),
                Arguments.of("caption of two lines", SpaceLabel.BEDROOM, "a\nb", true, true, true, 1L, SHA),
                Arguments.of("no label", null, null, true, true, true, 1L, SHA));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("brokenInvariants")
    void create_brokenInvariant_refused(String broken, SpaceLabel label, String caption, boolean takenAtUnit,
                                        boolean unitUnoccupied, boolean takenWhilePermitted, long sizeBytes,
                                        String sha256) {
        assertThrows(IllegalArgumentException.class, () -> ListingPhoto.create(PHOTO_ID, LISTING_ID, "sale-1", KEY,
                "staff-1", CAPTURED, label, caption, takenAtUnit, unitUnoccupied, takenWhilePermitted, sizeBytes, sha256,
                NOW), broken);
    }

    /** The invariants of the claim and the receipt, as the table's CHECKs have them (spec 5.4). */
    @Test
    void load_brokenInvariant_refused() {
        assertAll(
                () -> assertRefused(PhotoStatus.AWAITING_CONTENT, TOKEN, null, null, null),
                () -> assertRefused(PhotoStatus.AWAITING_CONTENT, null, NOW, null, null),
                () -> assertRefused(PhotoStatus.RECEIVED, null, null, null, QUARANTINE_KEY),
                () -> assertRefused(PhotoStatus.RECEIVED, null, null, NOW, null),
                () -> assertRefused(PhotoStatus.AWAITING_CONTENT, null, null, NOW, QUARANTINE_KEY),
                () -> assertRefused(PhotoStatus.RECEIVED, TOKEN, NOW, NOW, QUARANTINE_KEY),
                () -> assertRefused(null, null, null, null, null));
    }

    /** Each rule of E06-S12 spec 5.1 broken alone, from every status it names; what is not broken is a stored row. */
    @Test
    void load_eachBrokenInvariant_refused() {
        List<Executable> checks = new ArrayList<>();
        for (PhotoStatus status : PhotoStatus.values()) {
            boolean content = status != PhotoStatus.AWAITING_CONTENT;
            Instant receivedAt = content ? NOW : null;
            String key = content ? QUARANTINE_KEY : null;
            PhotoRejectionReason reason = status == PhotoStatus.REJECTED ? PhotoRejectionReason.UNREADABLE : null;
            Instant finishedAt = FINISHED.contains(status) ? NOW : null;
            PhotoRejectionReason otherReason = reason == null ? PhotoRejectionReason.UNREADABLE : null;

            checks.add(() -> assertEquals(status, loaded(status, null, null, receivedAt, key, reason, finishedAt)
                    .status()));
            checks.add(() -> assertRefused(status, null, null, content ? null : NOW, key, reason, finishedAt));
            checks.add(() -> assertRefused(status, null, null, receivedAt, content ? null : QUARANTINE_KEY, reason,
                    finishedAt));
            checks.add(() -> assertRefused(status, null, null, receivedAt, key, otherReason, finishedAt));
            checks.add(() -> assertRefused(status, null, null, receivedAt, key, reason, finishedAt == null ? NOW : null));
            if (content) {
                checks.add(() -> assertRefused(status, TOKEN, NOW, receivedAt, key, reason, finishedAt));
            }
        }
        assertAll(checks);
    }

    @Test
    void isLive_deadlineAndClaimEdges_liveOnlyBeforeBoth() {
        ListingPhoto awaiting = photo();
        assertTrue(awaiting.isLive(DEADLINE.minus(TICK)));
        assertFalse(awaiting.isLive(DEADLINE));
        assertFalse(awaiting.isExpired(DEADLINE.minus(TICK)));
        assertTrue(awaiting.isExpired(DEADLINE));

        ListingPhoto claimed = photo();
        Instant claimStart = DEADLINE.minus(TICK);
        Instant claimEnd = claimStart.plus(Duration.ofMinutes(15));
        claimed.claim(TOKEN, claimStart);
        assertTrue(claimed.isLive(DEADLINE), "a live claim keeps a photo live past its deadline");
        assertTrue(claimed.isLive(claimEnd.minus(TICK)));
        assertTrue(claimed.hasLiveClaim(claimEnd.minus(TICK)));
        assertFalse(claimed.isLive(claimEnd));
        assertFalse(claimed.hasLiveClaim(claimEnd));
        assertTrue(claimed.isExpired(claimEnd));

        ListingPhoto received = received();
        assertTrue(received.isLive(DEADLINE.plus(Duration.ofDays(400))));
        assertFalse(received.isExpired(DEADLINE.plus(Duration.ofDays(400))));
        assertFalse(received.hasLiveClaim(NOW));
    }

    @Test
    void claim_receivedPastDeadlineOrLiveClaim_refused() {
        ListingPhoto received = received();
        assertThrows(IllegalStateException.class, () -> received.claim(OTHER_TOKEN, NOW));

        ListingPhoto late = photo();
        assertTrue(late.isPastDeadline(DEADLINE));
        assertFalse(late.isPastDeadline(DEADLINE.minus(TICK)));
        assertThrows(IllegalStateException.class, () -> late.claim(TOKEN, DEADLINE));
        assertNull(late.claimTokenOrNull());

        ListingPhoto claimed = photo();
        claimed.claim(TOKEN, NOW);
        assertThrows(IllegalStateException.class,
                () -> claimed.claim(OTHER_TOKEN, NOW.plus(Duration.ofMinutes(15)).minus(TICK)));
        assertEquals(TOKEN, claimed.claimTokenOrNull());
        assertThrows(IllegalArgumentException.class, () -> photo().claim(" ", NOW));
    }

    @Test
    void claim_expiredClaimBeforeDeadline_newToken() {
        ListingPhoto photo = photo();
        photo.claim(TOKEN, NOW);
        assertEquals(NOW.plus(Duration.ofMinutes(15)), photo.claimedUntilOrNull());

        Instant secondStart = NOW.plus(Duration.ofMinutes(15));
        photo.claim(OTHER_TOKEN, secondStart);

        assertEquals(OTHER_TOKEN, photo.claimTokenOrNull());
        assertEquals(secondStart.plus(Duration.ofMinutes(15)), photo.claimedUntilOrNull());
        assertEquals(PhotoStatus.AWAITING_CONTENT, photo.status());
    }

    @Test
    void receive_otherToken_refused() {
        ListingPhoto claimed = photo();
        claimed.claim(TOKEN, NOW);
        assertThrows(IllegalStateException.class, () -> claimed.receive(OTHER_TOKEN, NOW, QUARANTINE_KEY));
        assertEquals(PhotoStatus.AWAITING_CONTENT, claimed.status());

        assertThrows(IllegalStateException.class, () -> photo().receive(TOKEN, NOW, QUARANTINE_KEY), "no claim");
        assertThrows(IllegalStateException.class, () -> received().receive(TOKEN, NOW, QUARANTINE_KEY));
    }

    /** A lapsed claim that nobody replaced still holds its token, so its late commit is taken (spec 4.3 row 19). */
    @Test
    void receive_currentToken_receivedClaimCleared() {
        ListingPhoto photo = photo();
        photo.claim(TOKEN, NOW);
        Instant receivedAt = NOW.plus(Duration.ofMinutes(16));

        photo.receive(TOKEN, receivedAt, QUARANTINE_KEY);

        assertEquals(PhotoStatus.RECEIVED, photo.status());
        assertEquals(receivedAt, photo.receivedAtOrNull());
        assertEquals(QUARANTINE_KEY, photo.quarantineKeyOrNull());
        assertNull(photo.claimTokenOrNull());
        assertNull(photo.claimedUntilOrNull());
    }

    @Test
    void release_otherToken_unchanged() {
        ListingPhoto photo = photo();
        photo.claim(TOKEN, NOW);

        photo.release(OTHER_TOKEN);
        assertEquals(TOKEN, photo.claimTokenOrNull());
        assertTrue(photo.hasLiveClaim(NOW));

        photo.release(TOKEN);
        assertNull(photo.claimTokenOrNull());
        assertNull(photo.claimedUntilOrNull());
        assertFalse(photo.hasLiveClaim(NOW));
    }

    /** A finished photo stays one of its revision's photos until it is taken out (E06-S12 spec 3.6, 5.1). */
    @ParameterizedTest
    @EnumSource(value = PhotoStatus.class, names = {"READY", "REJECTED", "FAILED"})
    void isLive_eachFinishedStatus_live(PhotoStatus status) {
        ListingPhoto finished = finished(status);

        assertTrue(finished.isLive(NOW));
        assertTrue(finished.isLive(DEADLINE.plus(Duration.ofDays(400))));
        assertFalse(finished.isExpired(DEADLINE.plus(Duration.ofDays(400))));
    }

    @Test
    void hasContent_eachStatus_allButAwaiting() {
        assertFalse(photo().hasContent());
        assertTrue(received().hasContent());
        FINISHED.forEach(status -> assertTrue(finished(status).hasContent(), status.name()));
    }

    @Test
    void isProcessingDelayed_threeMinuteBound_onlyReceived() {
        Instant threeMinutesLater = NOW.plus(Duration.ofMinutes(3));

        assertFalse(received().isProcessingDelayed(threeMinutesLater.minus(TICK)));
        assertTrue(received().isProcessingDelayed(threeMinutesLater));
        assertFalse(photo().isProcessingDelayed(threeMinutesLater));
        FINISHED.forEach(status -> assertFalse(finished(status).isProcessingDelayed(threeMinutesLater), status.name()));
    }

    @Test
    void readyRejectFail_fromReceived_statusReasonAndTime() {
        Instant later = NOW.plus(Duration.ofMinutes(2));
        ListingPhoto ready = received();
        ListingPhoto rejected = received();
        ListingPhoto failed = received();

        ready.ready(later);
        rejected.reject(PhotoRejectionReason.MALWARE_DETECTED, later);
        failed.fail(later);

        assertAll(
                () -> assertOutcome(ready, PhotoStatus.READY, null, later),
                () -> assertOutcome(rejected, PhotoStatus.REJECTED, PhotoRejectionReason.MALWARE_DETECTED, later),
                () -> assertOutcome(failed, PhotoStatus.FAILED, null, later),
                () -> assertEquals(QUARANTINE_KEY, ready.quarantineKeyOrNull(), "the record of where its source was"),
                () -> assertThrows(IllegalArgumentException.class, () -> received().reject(null, later)));
    }

    @Test
    void readyRejectFail_fromEveryOtherStatus_refused() {
        Instant later = NOW.plus(Duration.ofMinutes(2));
        List<ListingPhoto> others = new ArrayList<>(FINISHED.stream().map(ListingPhotoTest::finished).toList());
        others.add(photo());

        for (ListingPhoto photo : others) {
            PhotoStatus status = photo.status();
            PhotoRejectionReason reason = photo.rejectionReasonOrNull();
            Instant finishedAt = photo.finishedAtOrNull();
            assertThrows(IllegalStateException.class, () -> photo.ready(later), status.name());
            assertThrows(IllegalStateException.class, () -> photo.reject(PhotoRejectionReason.ANIMATED, later),
                    status.name());
            assertThrows(IllegalStateException.class, () -> photo.fail(later), status.name());
            assertOutcome(photo, status, reason, finishedAt);
        }
    }

    /** The claim is asked for inside the 60 minutes of the upload, so only the status can refuse it. */
    @ParameterizedTest
    @EnumSource(value = PhotoStatus.class, names = {"READY", "REJECTED", "FAILED"})
    void claimReceiveRelease_finishedPhoto_refusedOrUnchanged(PhotoStatus status) {
        ListingPhoto photo = finished(status);
        Instant inTime = NOW.plus(Duration.ofMinutes(1));

        assertThrows(IllegalStateException.class, () -> photo.claim(TOKEN, inTime));
        assertThrows(IllegalStateException.class, () -> photo.receive(TOKEN, inTime, QUARANTINE_KEY));
        photo.release(TOKEN);

        assertOutcome(photo, status, status == PhotoStatus.REJECTED ? PhotoRejectionReason.UNREADABLE : null, NOW);
        assertNull(photo.claimTokenOrNull());
        assertEquals(NOW, photo.receivedAtOrNull());
    }

    @Test
    void rejectionReason_everyLibraryReason_mappedByName() {
        for (MediaStatusReason reason : MediaStatusReason.values()) {
            assertEquals(reason.name(), PhotoRejectionReason.of(reason).name());
        }
        assertEquals(List.of("UNSUPPORTED_FORMAT", "UNREADABLE", "ANIMATED", "MOTION_PHOTO", "COMPOSITE_FILE",
                        "TOO_MANY_PIXELS", "MALWARE_DETECTED", "SCAN_LIMIT_EXCEEDED"),
                Arrays.stream(PhotoRejectionReason.values()).map(Enum::name).toList());
    }

    @Test
    void sameRequest_eachFieldDiffers_false() {
        ListingPhoto photo = photo();
        LocalDate otherDay = CAPTURED.minusDays(1);

        assertTrue(same(photo, LISTING_ID, "staff-1", CAPTURED, SpaceLabel.BEDROOM, "Phòng ngủ", 1_024, SHA));
        assertFalse(same(photo, "other", "staff-1", CAPTURED, SpaceLabel.BEDROOM, "Phòng ngủ", 1_024, SHA));
        assertFalse(same(photo, LISTING_ID, "staff-2", CAPTURED, SpaceLabel.BEDROOM, "Phòng ngủ", 1_024, SHA));
        assertFalse(same(photo, LISTING_ID, "staff-1", otherDay, SpaceLabel.BEDROOM, "Phòng ngủ", 1_024, SHA));
        assertFalse(same(photo, LISTING_ID, "staff-1", CAPTURED, SpaceLabel.KITCHEN, "Phòng ngủ", 1_024, SHA));
        assertFalse(same(photo, LISTING_ID, "staff-1", CAPTURED, SpaceLabel.BEDROOM, null, 1_024, SHA));
        assertFalse(same(photo, LISTING_ID, "staff-1", CAPTURED, SpaceLabel.BEDROOM, "Phòng ngủ", 1_025, SHA));
        assertFalse(same(photo, LISTING_ID, "staff-1", CAPTURED, SpaceLabel.BEDROOM, "Phòng ngủ", 1_024,
                "b".repeat(64)));
    }

    /** S11-AC-7: a caption never reaches a log through this text. */
    @Test
    void toString_hidesCaption() {
        assertFalse(photo().toString().contains("Phòng ngủ"));
    }

    private static boolean same(ListingPhoto photo, String listingId, String photographerId, LocalDate capturedOn,
                                SpaceLabel label, String caption, long sizeBytes, String sha256) {
        return photo.sameRequest(listingId, photographerId, capturedOn, label, caption, true, true, true, sizeBytes,
                sha256);
    }

    private static void assertRefused(PhotoStatus status, String claimToken, Instant claimedUntil, Instant receivedAt,
                                      String quarantineKey) {
        assertRefused(status, claimToken, claimedUntil, receivedAt, quarantineKey, null, null);
    }

    private static void assertRefused(PhotoStatus status, String claimToken, Instant claimedUntil, Instant receivedAt,
                                      String quarantineKey, PhotoRejectionReason reason, Instant finishedAt) {
        assertThrows(IllegalArgumentException.class, () -> loaded(status, claimToken, claimedUntil, receivedAt,
                quarantineKey, reason, finishedAt), () -> status + " " + claimToken + " " + receivedAt + " "
                + quarantineKey + " " + reason + " " + finishedAt);
    }

    private static void assertOutcome(ListingPhoto photo, PhotoStatus status, PhotoRejectionReason reason,
                                      Instant finishedAt) {
        assertEquals(status, photo.status());
        assertEquals(reason, photo.rejectionReasonOrNull());
        assertEquals(finishedAt, photo.finishedAtOrNull());
    }

    private static ListingPhoto loaded(PhotoStatus status, String claimToken, Instant claimedUntil, Instant receivedAt,
                                       String quarantineKey, PhotoRejectionReason reason, Instant finishedAt) {
        return ListingPhoto.load(PHOTO_ID, LISTING_ID, "sale-1", KEY, "staff-1", CAPTURED, SpaceLabel.BEDROOM, null,
                true, true, true, 1_024, SHA, status, NOW, DEADLINE, claimToken, claimedUntil, receivedAt, quarantineKey,
                reason, finishedAt);
    }

    /** Received and finished at {@link #NOW}; a rejected one is unreadable. */
    private static ListingPhoto finished(PhotoStatus status) {
        return loaded(status, null, null, NOW, QUARANTINE_KEY,
                status == PhotoStatus.REJECTED ? PhotoRejectionReason.UNREADABLE : null, NOW);
    }

    private static ListingPhoto photo() {
        return ListingPhoto.create(PHOTO_ID, LISTING_ID, "sale-1", KEY, "staff-1", CAPTURED, SpaceLabel.BEDROOM,
                "Phòng ngủ", true, true, true, 1_024, SHA, NOW);
    }

    private static ListingPhoto received() {
        return ListingPhoto.load(PHOTO_ID, LISTING_ID, "sale-1", KEY, "staff-1", CAPTURED, SpaceLabel.BEDROOM,
                "Phòng ngủ", true, true, true, 1_024, SHA, PhotoStatus.RECEIVED, NOW, DEADLINE, null, null, NOW,
                QUARANTINE_KEY, null, null);
    }
}
