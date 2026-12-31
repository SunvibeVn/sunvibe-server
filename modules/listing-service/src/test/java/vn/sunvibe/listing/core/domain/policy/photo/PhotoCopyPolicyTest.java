package vn.sunvibe.listing.core.domain.policy.photo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.policy.photo.PhotoCopyPolicy.Difference;
import vn.sunvibe.listing.core.domain.policy.photo.PhotoCopyPolicy.NewAttempt;
import vn.sunvibe.listing.core.domain.policy.photo.PhotoCopyPolicy.Retry;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository.ReadyPhoto;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the copies of a listing should be against what they are, and the limits of an attempt (listing-publish E06-S14 spec
 * 3.4 to 3.6, 5.3 step 4).
 */
class PhotoCopyPolicyTest {

    private static final Instant NOW = Instant.parse("2026-12-31T03:00:00Z");
    private static final Duration TICK = Duration.ofNanos(1_000);
    private static final String LISTING = "01LISTING00000000000000001";
    private static final String TOKEN = "01TOKEN0000000000000000001";
    private static final String BEDROOM = "01PHOTO0000000000000BEDRM1";
    private static final String KITCHEN = "01PHOTO0000000000000KTCHN1";
    private static final String IMAGE = "ab".repeat(16);

    @Test
    void difference_shownWithoutCopy_attemptOneDueNow() {
        Difference difference = difference(List.of(photo(KITCHEN), photo(BEDROOM)), List.of(), Set.of(), Set.of(), null);

        assertEquals(List.of(new NewAttempt(KITCHEN, 1, NOW), new NewAttempt(BEDROOM, 1, NOW)), difference.starting(),
                "the order of the shown photos");
        assertEquals(List.of(), difference.leaving());
        assertFalse(difference.isEmpty());
        assertFalse(difference.removesLive());
    }

    @Test
    void difference_copyingOrLiveWithRow_empty() {
        assertTrue(difference(List.of(photo(BEDROOM)), List.of(copying(BEDROOM)), Set.of(), Set.of(), null).isEmpty());
        assertTrue(difference(List.of(photo(BEDROOM)), List.of(live(BEDROOM)), Set.of(IMAGE), Set.of(), null).isEmpty());
    }

    @Test
    void difference_notShown_copyingAndLiveLeave() {
        PhotoCopy copying = copying(BEDROOM);
        PhotoCopy live = live(KITCHEN);

        Difference both = difference(List.of(), List.of(copying, live), Set.of(IMAGE), Set.of(), null);
        assertEquals(List.of(copying, live), both.leaving());
        assertEquals(List.of(), both.starting());
        assertTrue(both.removesLive());

        assertFalse(difference(List.of(), List.of(copying), Set.of(), Set.of(), null).removesLive(),
                "an attempt that never went live has no removal event");
    }

    /** After a pause the publication and its image rows are gone, so the old copy counts as left. */
    @Test
    void difference_liveWithoutRow_leavesAndStartsAnew() {
        PhotoCopy live = live(BEDROOM);

        Difference difference = difference(List.of(photo(BEDROOM)), List.of(live), Set.of(), Set.of(), null);

        assertEquals(List.of(live), difference.leaving());
        assertEquals(List.of(new NewAttempt(BEDROOM, 1, NOW)), difference.starting());
        assertTrue(difference.removesLive());
    }

    @Test
    void difference_onlyRemovingLeft_startsAnew() {
        Difference difference =
                difference(List.of(photo(BEDROOM)), List.of(removing(BEDROOM)), Set.of(), Set.of(), null);

        assertEquals(List.of(), difference.leaving(), "it is on its way out already");
        assertEquals(List.of(new NewAttempt(BEDROOM, 1, NOW)), difference.starting());
    }

    @Test
    void difference_failedPhoto_noAttempt() {
        Difference difference = difference(List.of(photo(BEDROOM), photo(KITCHEN)), List.of(), Set.of(), Set.of(BEDROOM), null);

        assertEquals(List.of(new NewAttempt(KITCHEN, 1, NOW)), difference.starting(), "the listing's other photos go on");
    }

    @Test
    void difference_retry_itsNumberAndTime() {
        Retry retry = new Retry(BEDROOM, 3, NOW.plus(Duration.ofMinutes(2)));

        assertEquals(
                List.of(new NewAttempt(BEDROOM, 3, NOW.plus(Duration.ofMinutes(2))), new NewAttempt(KITCHEN, 1, NOW)),
                difference(List.of(photo(BEDROOM), photo(KITCHEN)), List.of(), Set.of(), Set.of(), retry).starting());
        assertTrue(difference(List.of(), List.of(), Set.of(), Set.of(), retry).isEmpty(), "no longer shown");
    }

    /** listing-publish E06-S14 spec 3.6: a mark lets no copy begin or become public, and takes no public one away. */
    @Test
    void difference_markedPhoto_eachStateOfItsCopy() {
        List<ReadyPhoto> marked = List.of(new ReadyPhoto(BEDROOM, 1, true, SpaceLabel.BEDROOM, null, day(), true));
        PhotoCopy copying = copying(BEDROOM);
        PhotoCopy live = live(BEDROOM);

        assertTrue(difference(marked, List.of(), Set.of(), Set.of(), null).isEmpty(), "none: no attempt");
        assertTrue(difference(marked, List.of(), Set.of(), Set.of(), new Retry(BEDROOM, 2, NOW)).isEmpty(), "nor a retry");
        assertEquals(new Difference(List.of(copying), List.of()),
                difference(marked, List.of(copying), Set.of(), Set.of(), null), "COPYING leaves");
        assertTrue(difference(marked, List.of(live), Set.of(IMAGE), Set.of(), null).isEmpty(), "LIVE with a row stays");
        assertEquals(new Difference(List.of(live), List.of()),
                difference(marked, List.of(live), Set.of(), Set.of(), null), "LIVE without one leaves");
    }

    @ParameterizedTest
    @CsvSource({"1, PT30S", "2, PT1M", "3, PT2M", "4, PT5M", "5, PT10M", "6, "})
    void retryAfter_eachAttempt_waitsOfTheSpec(int attemptNo, Duration waitOrNull) {
        assertEquals(Optional.ofNullable(waitOrNull).map(wait -> new Retry(BEDROOM, attemptNo + 1, NOW.plus(wait))),
                PhotoCopyPolicy.retryAfter(copying(BEDROOM, attemptNo), PhotoCopyErrorCode.PUBLIC_STORE_UNAVAILABLE, NOW));
    }

    /** What is missing or different in the private store stays so: nothing is tried again by itself. */
    @ParameterizedTest
    @EnumSource(PhotoCopyErrorCode.class)
    void retryAfter_permanentCode_empty(PhotoCopyErrorCode code) {
        boolean permanent = EnumSet.of(PhotoCopyErrorCode.SOURCE_MISSING, PhotoCopyErrorCode.SOURCE_DIFFERS).contains(code);

        assertEquals(permanent, code.permanent());
        assertEquals(permanent, PhotoCopyPolicy.retryAfter(copying(BEDROOM), code, NOW).isEmpty());
    }

    @Test
    void mayWrite_tenSecondsLeft_yesOneMicrosecondLess_no() {
        Instant leaseUntil = NOW.plus(Duration.ofSeconds(10));

        assertTrue(PhotoCopyPolicy.mayWrite(leaseUntil, NOW));
        assertFalse(PhotoCopyPolicy.mayWrite(leaseUntil, NOW.plus(TICK)));
    }

    /** A write whose answer was lost can land until the lease and its own deadline are over; a minute more is the margin. */
    @Test
    void secondPassAt_claimedOrNot() {
        PhotoCopy claimed = copying(BEDROOM);
        PhotoCopy neverClaimed = new PhotoCopy(IMAGE, BEDROOM, LISTING, PhotoCopyState.COPYING, 1, NOW, null, null, null,
                null, null, 0);

        assertEquals(claimed.leaseUntilOrNull().plusSeconds(70), PhotoCopyPolicy.secondPassAt(claimed, NOW));
        assertEquals(NOW.plusSeconds(70), PhotoCopyPolicy.secondPassAt(neverClaimed, NOW));
    }

    /** listing-publish BR-13: what left the page is gone from the image host within 10 minutes. */
    @Test
    void limits_oneAttempt_fitIn10Minutes() {
        assertEquals(NOW.plus(Duration.ofMinutes(2)), PhotoCopyPolicy.leaseEnd(NOW));
        assertEquals(Duration.ofSeconds(190), PhotoCopyPolicy.LEASE.plus(PhotoCopyPolicy.SECOND_PASS_AFTER));
        assertEquals(30, PhotoCopyPolicy.COPIES_PER_REMOVAL * PhotoCopy.keysOf(IMAGE).size(), "addresses of one purge");
        assertTrue(PhotoCopyPolicy.LEASE.compareTo(PhotoCopyPolicy.CALL.multipliedBy(4)) > 0,
                "a lease outlasts the two reads and the two writes of an attempt");
    }

    private static Difference difference(List<ReadyPhoto> shown, List<PhotoCopy> notGone, Set<String> imageIdsWithRow,
                                         Set<String> failedPhotoIds, Retry retryOrNull) {
        return PhotoCopyPolicy.difference(shown, notGone, imageIdsWithRow, failedPhotoIds, retryOrNull, NOW);
    }

    private static ReadyPhoto photo(String photoId) {
        return new ReadyPhoto(photoId, 1, false, SpaceLabel.BEDROOM, null, day(), false);
    }

    private static LocalDate day() {
        return LocalDate.of(2026, 12, 20);
    }

    private static PhotoCopy copying(String photoId) {
        return copying(photoId, 1);
    }

    private static PhotoCopy copying(String photoId, int attemptNo) {
        return new PhotoCopy("cd".repeat(16), photoId, LISTING, PhotoCopyState.COPYING, attemptNo, NOW, TOKEN,
                PhotoCopyPolicy.leaseEnd(NOW), null, null, null, 0);
    }

    private static PhotoCopy live(String photoId) {
        return new PhotoCopy(IMAGE, photoId, LISTING, PhotoCopyState.LIVE, 1, NOW, TOKEN, PhotoCopyPolicy.leaseEnd(NOW), NOW,
                null, null, 0);
    }

    private static PhotoCopy removing(String photoId) {
        return new PhotoCopy(IMAGE, photoId, LISTING, PhotoCopyState.REMOVING, 1, NOW, TOKEN, PhotoCopyPolicy.leaseEnd(NOW),
                NOW, NOW, null, 0);
    }
}
