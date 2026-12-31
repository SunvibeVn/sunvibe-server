package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.service.PhotoCopySteps.StepOutcome;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoCopyRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoCopyRepository.Failure;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoCopyRepository.Stored;
import vn.sunvibe.listing.core.testsupport.ReadyPhotos;
import vn.sunvibe.shared.outbox.ListingChangedEvent;
import vn.sunvibe.shared.outbox.ListingPhotoRemovalEvent;
import vn.sunvibe.shared.outbox.OutboxEvent;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.LISTING;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.NOW;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.ON;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.SWITCHED_OFF;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.UNIT;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.drawn;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.row;

/**
 * The steps that every caller of the public photo copies shares (listing-publish E06-S14 spec 5.3, 5.4): exactly the
 * photos shown now have a copy or an attempt, under the listing's row lock, and a second run changes nothing; an attempt
 * goes live only while its photo may be shown and its lease holds; a failed one is followed by the next or by a record.
 */
class PhotoCopyStepsTest {

    private static final Set<String> WRITES = Set.of("deleteImageRows", "beginRemoval", "insertAttempt",
            "append " + ListingPhotoRemovalEvent.TYPE);
    /** Spec 3.1, conditions 2 to 4 for photo 1, a bedroom of revision 1, one broken at a time. */
    private static final Map<String, Consumer<PhotoCopyWorld>> REASONS_TO_HIDE = reasonsToHide();

    private final PhotoCopyWorld world = new PhotoCopyWorld();

    @Test
    void converge_shownPhotos_oneAttemptEach() {
        world.ready.in(1, 1, SpaceLabel.BEDROOM, false);
        world.ready.in(1, 2, SpaceLabel.EXTERIOR, true);

        world.steps(ON).converge(LISTING, NOW, null);

        assertAll(
                () -> assertEquals(List.of(attempt(1, 1), attempt(2, 2)), world.copies.stored()),
                () -> assertEquals(List.of(), world.outbox.events()));
    }

    /** SV-524: either item of the permission alone. */
    @Test
    void converge_permissionOfOneLabel_attemptOfItsPhotosOnly() {
        world.ready.in(1, 1, SpaceLabel.BEDROOM, false);
        world.ready.in(1, 2, SpaceLabel.EXTERIOR, true);
        world.permission(false, true);

        world.steps(ON).converge(LISTING, NOW, null);

        assertEquals(List.of(attempt(1, 2)), world.copies.stored());
    }

    /** Only the revision that is live and whose stored decision approved it has photos the public may see (S13 N-8). */
    @Test
    void converge_eachRevisionStatus_onlyTheLiveApproved() {
        Map<String, List<String>> recorded = new LinkedHashMap<>();
        Map<String, List<String>> expected = new LinkedHashMap<>();
        for (RevisionStatus status : RevisionStatus.values()) {
            if (status == RevisionStatus.LIVE) {
                continue;
            }
            PhotoCopyWorld other = new PhotoCopyWorld();
            other.ready.in(2, 1, SpaceLabel.BEDROOM, true);
            other.steps(ON).converge(LISTING, NOW, null);
            recorded.put(status.name(), other.recorded());
            expected.put(status.name(), List.of());
        }
        PhotoCopyWorld notApproved = new PhotoCopyWorld();
        notApproved.copies.nothingApprovedLive(LISTING);
        notApproved.ready.in(1, 1, SpaceLabel.BEDROOM, true);
        notApproved.steps(ON).converge(LISTING, NOW, null);
        recorded.put("live, not approved", notApproved.recorded());
        expected.put("live, not approved", List.of());
        world.ready.in(1, 1, SpaceLabel.BEDROOM, true);
        world.steps(ON).converge(LISTING, NOW, null);
        recorded.put("live, approved", world.recorded());
        expected.put("live, approved", List.of(row(1, PhotoCopyState.COPYING)));

        assertEquals(expected, recorded);
    }

    /** Spec 3.1, conditions 2 to 4, one broken at a time; an entry that cannot be read counts as not shown. */
    @Test
    void converge_eachReasonToHide_copiesLeave() {
        Map<String, Consumer<PhotoCopyWorld>> reasons = new LinkedHashMap<>(REASONS_TO_HIDE);
        reasons.put("an entry that cannot be read", hidden -> hidden.units.availability(new UnitAvailabilityFacts(UNIT,
                "P101", "RESERVED", false)));
        Map<String, List<String>> recorded = new LinkedHashMap<>();
        Map<String, List<String>> expected = new LinkedHashMap<>();
        reasons.forEach((name, hide) -> {
            PhotoCopyWorld hidden = new PhotoCopyWorld();
            hidden.ready.in(1, 1, SpaceLabel.BEDROOM, true);
            hidden.ready.live(1, 1);
            hide.accept(hidden);
            hidden.steps(ON).converge(LISTING, NOW, null);
            recorded.put(name, hidden.recorded());
            expected.put(name, List.of(row(1, PhotoCopyState.REMOVING)));
        });

        assertEquals(expected, recorded);
    }

    @Test
    void converge_liveLeaves_imageRowGoneOneRemovalEvent() {
        world.ready.in(1, 1, SpaceLabel.EXTERIOR, false);
        world.ready.in(1, 2, SpaceLabel.EXTERIOR, true);
        world.ready.in(1, 3, SpaceLabel.BEDROOM, false);
        world.ready.live(1, 1, 2, 3);
        world.permission(true, false);

        world.steps(ON).converge(LISTING, NOW, null);

        assertAll(
                () -> assertEquals(List.of(row(1, PhotoCopyState.REMOVING), row(2, PhotoCopyState.REMOVING),
                        row(3, PhotoCopyState.LIVE)), world.recorded()),
                () -> assertEquals(Set.of(ReadyPhotos.imageId(3)), world.copies.findImageIdsWithRow(LISTING)),
                () -> assertEquals(NOW, world.copy(ReadyPhotos.imageId(1)).removingAtOrNull()),
                () -> assertEquals(List.of(ListingPhotoRemovalEvent.now(LISTING)), world.outbox.events()));
    }

    /** An attempt that never went live is the worker's to remove: its first pass is due at once. */
    @Test
    void converge_onlyAttemptsLeave_noEvent() {
        world.ready.in(1, 1, SpaceLabel.BEDROOM, true);
        world.copying(1, 1, NOW.plusSeconds(60));
        world.state(ListingState.PAUSED);

        world.steps(ON).converge(LISTING, NOW, null);

        Stored left = world.copies.stored(ReadyPhotos.imageId(1));
        assertAll(
                () -> assertEquals(PhotoCopyState.REMOVING, left.copy().state()),
                () -> assertEquals(NOW, left.passDueAtOrNull()),
                () -> assertEquals(List.of(), world.outbox.events()));
    }

    @Test
    void converge_twice_secondWritesNothing() {
        world.ready.in(1, 1, SpaceLabel.BEDROOM, true);
        world.ready.in(1, 2, SpaceLabel.BEDROOM, false);
        world.ready.in(1, 3, SpaceLabel.EXTERIOR, false);
        world.ready.live(1, 1, 3);
        world.permission(true, false);
        PhotoCopySteps steps = world.steps(ON);
        steps.converge(LISTING, NOW, null);
        List<Stored> first = world.copies.stored();
        world.calls.clear();

        steps.converge(LISTING, NOW.plusSeconds(5), null);

        assertAll(
                () -> assertEquals(List.of(row(1, PhotoCopyState.LIVE), row(3, PhotoCopyState.REMOVING),
                        row(2, PhotoCopyState.COPYING)), world.recorded()),
                () -> assertEquals(first, world.copies.stored()),
                () -> assertEquals(List.of(), writes()),
                () -> assertEquals(1, world.outbox.events().size()));
    }

    /** Spec 3.4: a photo that waits for an operator gets no attempt, and stops no other one. */
    @Test
    void converge_failedPhoto_noneOthersGoOn() {
        world.ready.in(1, 1, SpaceLabel.BEDROOM, true);
        world.ready.in(1, 2, SpaceLabel.BEDROOM, false);
        world.ready.in(1, 3, SpaceLabel.EXTERIOR, false);
        world.ready.live(1, 3);
        world.copies.recordFailure(ReadyPhotos.photoId(1), LISTING, PhotoCopyErrorCode.SOURCE_MISSING, 1, NOW);
        world.permission(true, false);

        world.steps(ON).converge(LISTING, NOW, null);

        assertEquals(List.of(row(3, PhotoCopyState.REMOVING), row(2, PhotoCopyState.COPYING)), world.recorded());
    }

    /** ADR-013 amendment, point 7: off means that no photo is shown, whatever E05 and the listing say. */
    @Test
    void converge_publicationOff_everythingLeavesNoE05Read() {
        world.ready.in(1, 1, SpaceLabel.BEDROOM, true);
        world.ready.in(1, 2, SpaceLabel.BEDROOM, false);
        world.ready.in(1, 3, SpaceLabel.BEDROOM, false);
        world.ready.live(1, 1);
        world.copying(2, 1, NOW.plusSeconds(60));
        world.calls.clear();

        world.steps(SWITCHED_OFF).converge(LISTING, NOW, null);

        assertAll(
                () -> assertEquals(List.of(row(1, PhotoCopyState.REMOVING), row(2, PhotoCopyState.REMOVING)),
                        world.recorded()),
                () -> assertEquals(List.of(), world.rights.calls()),
                () -> assertEquals(List.of(), world.calls.stream().filter("findReadyPhotos"::equals).toList()),
                () -> assertEquals(List.of(ListingPhotoRemovalEvent.now(LISTING)), world.outbox.events()));
    }

    @Test
    void converge_unknownListing_nothing() {
        String unknown = "01JFQ9P0000000000000000009";
        world.copies.approvedLive(unknown, 1);

        world.steps(ON).converge(unknown, NOW, null);

        assertAll(
                () -> assertEquals(List.of("lockRow"), world.calls),
                () -> assertEquals(List.of(), world.copies.stored()),
                () -> assertEquals(List.of(), world.outbox.events()));
    }

    /** Spec 5.12: the listing's row before E05 and the copies; the rows a removal takes before the copies it moves. */
    @Test
    void converge_rowLockFirst() {
        world.ready.in(1, 1, SpaceLabel.EXTERIOR, true);
        world.ready.in(1, 2, SpaceLabel.BEDROOM, false);
        world.ready.live(1, 1);
        world.permission(true, false);
        world.calls.clear();

        world.steps(ON).converge(LISTING, NOW, null);

        assertAll(
                () -> assertEquals("lockRow", world.calls.getFirst()),
                () -> assertEquals(1, world.calls.stream().filter("lockRow"::equals).count()),
                () -> assertTrue(world.calls.contains("reviews"), "E05 is read without a lock"),
                () -> assertEquals(List.of("deleteImageRows", "beginRemoval", "insertAttempt",
                        "append " + ListingPhotoRemovalEvent.TYPE), writes()));
    }

    /** The row lock excludes a copy that moved meanwhile, so one that did is a defect and rolls everything back. */
    @Test
    void converge_copyMovedMeanwhile_refused() {
        world.ready.in(1, 1, SpaceLabel.BEDROOM, true);
        world.ready.live(1, 1);
        world.state(ListingState.PAUSED);
        InMemoryListingPhotoCopyRepository moved = new InMemoryListingPhotoCopyRepository(world.photos) {
            @Override
            public boolean beginRemoval(PhotoCopy copy, Instant now, PhotoCopyErrorCode codeOrNull) {
                return false;
            }
        };
        moved.put(world.copy(ReadyPhotos.imageId(1)), null);
        PhotoCopySteps steps = new PhotoCopySteps(world.listings, world.photos, moved, world.conditions(), world.rights,
                ON, world.outbox, () -> drawn(1));

        assertThrows(IllegalStateException.class, () -> steps.converge(LISTING, NOW, null));
        assertEquals(List.of(), world.outbox.events());
    }

    /** ADR-013 decision 4: at least 128 random bits for each attempt, so no address can be guessed or comes back. */
    @Test
    void imageId_newEachTime_32LowerHex() {
        IntStream.rangeClosed(1, 20).forEach(number -> world.ready.in(1, number, SpaceLabel.BEDROOM, number == 1));

        new PhotoCopySteps(world.listings, world.photos, world.copies, world.conditions(), world.rights, ON,
                world.outbox).converge(LISTING, NOW, null);

        Set<String> imageIds = world.copies.stored().stream().map(stored -> stored.copy().imageId())
                .collect(Collectors.toSet());
        assertAll(
                () -> assertEquals(20, imageIds.size()),
                () -> assertTrue(imageIds.stream().allMatch(imageId -> imageId.matches("[0-9a-f]{32}"))),
                () -> assertEquals(20, imageIds.stream().map(imageId -> imageId.substring(0, 16)).distinct().count()),
                () -> assertEquals(20, imageIds.stream().map(imageId -> imageId.substring(16)).distinct().count()));
    }

    /** Spec 5.4, step to live: the copy, its image row in the live revision and the listing's event, all or none. */
    @Test
    void goLive_everyConditionHolds_liveRowEvent() {
        world.ready.in(1, 1, SpaceLabel.BEDROOM, false);
        world.ready.in(1, 2, SpaceLabel.EXTERIOR, true);
        PhotoCopy attempt = world.copying(2, 1, NOW.plusSeconds(60));

        StepOutcome outcome = world.steps(ON).goLive(attempt, () -> NOW.plusNanos(1_500));

        assertAll(
                () -> assertEquals(StepOutcome.LIVE, outcome),
                () -> assertEquals(PhotoCopyState.LIVE, world.copy(attempt.imageId()).state()),
                () -> assertEquals(NOW.plusNanos(1_000), world.copy(attempt.imageId()).liveAtOrNull()),
                () -> assertEquals(List.of(attempt.imageId() + " 2 true"), world.copies.findPublicPhotos(LISTING).stream()
                        .map(row -> row.imageId() + " " + row.place() + " " + row.cover()).toList()),
                () -> assertEquals(List.of(ListingChangedEvent.now(LISTING)), world.outbox.events()));
    }

    /** Spec 3.1 and 3.6: an attempt whose photo may not become public goes, and that is no failure of the photo. */
    @Test
    void goLive_eachConditionBroken_abandonedNoFailure() {
        Map<String, Consumer<PhotoCopyWorld>> broken = new LinkedHashMap<>(REASONS_TO_HIDE);
        broken.put("another revision live", hidden -> hidden.copies.approvedLive(LISTING, 2));
        broken.put("live revision not approved", hidden -> hidden.copies.nothingApprovedLive(LISTING));
        broken.put("marked", hidden -> hidden.photos.bar(ReadyPhotos.photoId(1), "REVIEWER", NOW));
        broken.put("publication off", hidden -> {
        });
        Map<String, Object> found = new LinkedHashMap<>();
        Map<String, Object> expected = new LinkedHashMap<>();
        broken.forEach((name, hide) -> {
            PhotoCopyWorld hidden = new PhotoCopyWorld();
            hidden.ready.in(1, 1, SpaceLabel.BEDROOM, true);
            PhotoCopy attempt = hidden.copying(1, 1, NOW.plusSeconds(60));
            hide.accept(hidden);
            StepOutcome outcome = hidden.steps(name.equals("publication off") ? SWITCHED_OFF : ON)
                    .goLive(attempt, () -> NOW);
            Stored left = hidden.copies.stored(attempt.imageId());
            found.put(name, Arrays.asList(outcome, left.copy().state(), left.passDueAtOrNull(), left.codeOrNull(),
                    hidden.copies.stored().size(), hidden.copies.failures().size(), hidden.outbox.events()));
            expected.put(name, Arrays.asList(StepOutcome.ABANDONED, PhotoCopyState.REMOVING, NOW, null, 1, 0,
                    List.of()));
        });

        assertEquals(expected, found);
    }

    /** ADR-013 amendment, point 2: a lost attempt is never resumed; whoever moved it removes it (races R-5, R-9). */
    @Test
    void goLive_attemptMovedOrLeaseEnded_lostNothingWritten() {
        world.ready.in(1, 1, SpaceLabel.BEDROOM, true);
        world.ready.in(1, 2, SpaceLabel.BEDROOM, false);
        world.ready.in(1, 3, SpaceLabel.BEDROOM, false);
        PhotoCopy removed = world.copying(1, 1, NOW.plusSeconds(60));
        world.copies.beginRemoval(removed, NOW, null);
        PhotoCopy lapsed = world.copying(2, 1, NOW);
        PhotoCopy claimedByAnother = world.copying(3, 1, NOW.plusSeconds(60));
        world.copies.put(new PhotoCopy(claimedByAnother.imageId(), claimedByAnother.photoId(), LISTING,
                PhotoCopyState.COPYING, 1, NOW.minusSeconds(60), "lease-other", NOW.plusSeconds(60), null, null, null, 0),
                null);
        List<Stored> before = world.copies.stored();

        List<StepOutcome> outcomes = Stream.of(removed, lapsed, claimedByAnother)
                .map(attempt -> world.steps(ON).goLive(attempt, () -> NOW)).toList();

        assertAll(
                () -> assertEquals(List.of(StepOutcome.LOST, StepOutcome.LOST, StepOutcome.LOST), outcomes),
                () -> assertEquals(before, world.copies.stored()),
                () -> assertEquals(Set.of(), world.copies.findImageIdsWithRow(LISTING)),
                () -> assertEquals(List.of(), world.outbox.events()));
    }

    /** Spec 5.12: the listing's row, then E05's agreement, then the copies; the last read is that of the image row. */
    @Test
    void goLive_order_rowLockShareLockReviewUpdate() {
        world.ready.in(1, 1, SpaceLabel.BEDROOM, true);
        PhotoCopy attempt = world.copying(1, 1, NOW.plusSeconds(60));

        world.steps(ON).goLive(attempt, () -> NOW);

        assertEquals(List.of("lockRow", "answerUnderShareLock", "review", "findReadyPhotos", "putLive", "linkImages",
                "findReadyPhotos", "append " + ListingChangedEvent.TYPE), world.calls);
    }

    /**
     * Both waits together can outlast what is left of a lease. The facts are judged as of the row lock, the lease as of
     * E05's lock.
     */
    @Test
    void goLive_leaseEndsDuringTheLockWait_lost() {
        world.ready.in(1, 1, SpaceLabel.BEDROOM, true);
        PhotoCopy attempt = world.copying(1, 1, NOW.plusSeconds(6));
        AtomicReference<Instant> time = new AtomicReference<>(NOW);
        world.whileRowLocks = () -> time.set(NOW.plusSeconds(3));
        world.whileAgreementLocks = () -> time.set(NOW.plusSeconds(6));

        StepOutcome outcome = world.steps(ON).goLive(attempt, time::get);

        assertAll(
                () -> assertEquals(StepOutcome.LOST, outcome),
                () -> assertEquals(PhotoCopyState.COPYING, world.copy(attempt.imageId()).state()),
                () -> assertEquals(Set.of(NOW.plusSeconds(3)), Set.copyOf(world.rights.instants())),
                () -> assertEquals(List.of(), world.outbox.events()));
    }

    /** The photo was judged shown behind the row lock, so a copy without its image row is a defect: all rolls back. */
    @Test
    void goLive_noImageRowWritten_refused() {
        world.ready.in(1, 1, SpaceLabel.BEDROOM, true);
        InMemoryListingPhotoCopyRepository noRow = new InMemoryListingPhotoCopyRepository(world.photos) {
            @Override
            public int linkImages(String listingId, int revisionNo, Collection<String> imageIds) {
                return 0;
            }
        };
        noRow.approvedLive(LISTING, 1);
        PhotoCopy attempt = world.copying(1, 1, NOW.plusSeconds(60));
        noRow.put(attempt, null);
        PhotoCopySteps steps = new PhotoCopySteps(world.listings, world.photos, noRow, world.conditions(), world.rights,
                ON, world.outbox, () -> drawn(1));

        assertThrows(IllegalStateException.class, () -> steps.goLive(attempt, () -> NOW));
        assertEquals(List.of(), world.outbox.events());
    }

    /** Spec 3.4, 3.5: 6 attempts, each under a new name, waiting 30 seconds, 1, 2, 5 and 10 minutes in between. */
    @Test
    void fail_retriedCode_nextNumberAfterItsWait() {
        Map<Integer, Object> found = new LinkedHashMap<>();
        Map<Integer, Object> expected = new LinkedHashMap<>();
        List<Integer> waits = List.of(30, 60, 120, 300, 600);
        for (int number = 1; number <= waits.size(); number++) {
            PhotoCopyWorld failing = new PhotoCopyWorld();
            failing.ready.in(1, 1, SpaceLabel.BEDROOM, true);
            PhotoCopy attempt = failing.copying(1, number, NOW.plusSeconds(60));
            boolean recorded = failing.steps(ON).fail(attempt, PhotoCopyErrorCode.PUBLIC_STORE_UNAVAILABLE, NOW);
            Stored left = failing.copies.stored(attempt.imageId());
            found.put(number, List.of(recorded, left.copy().state(), left.passDueAtOrNull(), left.codeOrNull(),
                    failing.copy(drawn(1)).attemptNo(), failing.copy(drawn(1)).dueAt(), failing.copies.failures()));
            expected.put(number, List.of(false, PhotoCopyState.REMOVING, NOW, PhotoCopyErrorCode.PUBLIC_STORE_UNAVAILABLE,
                    number + 1, NOW.plusSeconds(waits.get(number - 1)), Map.of()));
        }

        assertEquals(expected, found);
    }

    /** Spec 3.4: after the sixth attempt, or at once when another one would find the same, the photo waits for a person. */
    @Test
    void fail_sixthOrPermanent_failureRowNoAttempt() {
        Map<PhotoCopyErrorCode, Integer> endings = new LinkedHashMap<>();
        endings.put(PhotoCopyErrorCode.PUBLIC_STORE_UNAVAILABLE, 6);
        endings.put(PhotoCopyErrorCode.SOURCE_MISSING, 1);
        endings.put(PhotoCopyErrorCode.SOURCE_DIFFERS, 1);
        endings.forEach((code, number) -> {
            PhotoCopyWorld failing = new PhotoCopyWorld();
            failing.ready.in(1, 1, SpaceLabel.BEDROOM, true);
            PhotoCopy attempt = failing.copying(1, number, NOW.plusSeconds(60));

            boolean recorded = failing.steps(ON).fail(attempt, code, NOW);

            assertAll(code.name(),
                    () -> assertTrue(recorded),
                    () -> assertEquals(List.of(row(1, PhotoCopyState.REMOVING)), failing.recorded()),
                    () -> assertEquals(code, failing.copies.stored(attempt.imageId()).codeOrNull()),
                    () -> assertEquals(Map.of(ReadyPhotos.photoId(1), new Failure(LISTING, code, number, NOW)),
                            failing.copies.failures()));
        });
    }

    /** Spec 3.4: a photo that left meanwhile, or was marked, is not tried again, and it has not failed. */
    @Test
    void fail_photoNoLongerShown_noNextAttempt() {
        Map<String, Consumer<PhotoCopyWorld>> reasons = new LinkedHashMap<>(REASONS_TO_HIDE);
        reasons.put("marked", hidden -> hidden.photos.bar(ReadyPhotos.photoId(1), "REVIEWER", NOW));
        reasons.forEach((name, hide) -> {
            PhotoCopyWorld failing = new PhotoCopyWorld();
            failing.ready.in(1, 1, SpaceLabel.BEDROOM, true);
            PhotoCopy attempt = failing.copying(1, 1, NOW.plusSeconds(60));
            hide.accept(failing);

            boolean recorded = failing.steps(ON).fail(attempt, PhotoCopyErrorCode.UNEXPECTED, NOW);

            assertAll(name,
                    () -> assertFalse(recorded),
                    () -> assertEquals(List.of(row(1, PhotoCopyState.REMOVING)), failing.recorded()),
                    () -> assertEquals(Map.of(), failing.copies.failures()));
        });
    }

    /** The commit of the step to live succeeded and only its answer was lost: a live copy is not recorded as failed. */
    @Test
    void fail_attemptAlreadyLive_nothingWritten() {
        world.ready.in(1, 1, SpaceLabel.BEDROOM, true);
        world.ready.in(1, 2, SpaceLabel.BEDROOM, false);
        PhotoCopy first = world.copying(1, 1, NOW.plusSeconds(60));
        PhotoCopy sixth = world.copying(2, 6, NOW.plusSeconds(60));
        PhotoCopySteps steps = world.steps(ON);
        steps.goLive(first, () -> NOW);
        steps.goLive(sixth, () -> NOW);
        List<Stored> before = world.copies.stored();
        List<OutboxEvent> events = world.outbox.events();

        boolean firstRecorded = steps.fail(first, PhotoCopyErrorCode.UNEXPECTED, NOW);
        boolean sixthRecorded = steps.fail(sixth, PhotoCopyErrorCode.LEASE_ENDED, NOW);

        assertAll(
                () -> assertFalse(firstRecorded),
                () -> assertFalse(sixthRecorded),
                () -> assertEquals(List.of(row(1, PhotoCopyState.LIVE), row(2, PhotoCopyState.LIVE)), world.recorded()),
                () -> assertEquals(before, world.copies.stored()),
                () -> assertEquals(2, world.copies.findImageIdsWithRow(LISTING).size()),
                () -> assertEquals(Map.of(), world.copies.failures()),
                () -> assertEquals(events, world.outbox.events()));
    }

    /** The n-th name drawn, for the photo: attempt 1, due now, that nobody has claimed. */
    private static Stored attempt(int drawn, int photo) {
        return new Stored(new PhotoCopy(drawn(drawn), ReadyPhotos.photoId(photo), LISTING, PhotoCopyState.COPYING, 1, NOW,
                null, null, null, null, null, 0), null, null, null, NOW);
    }

    private static Map<String, Consumer<PhotoCopyWorld>> reasonsToHide() {
        Map<String, Consumer<PhotoCopyWorld>> reasons = new LinkedHashMap<>();
        reasons.put("paused", hidden -> hidden.state(ListingState.PAUSED));
        reasons.put("taken down", hidden -> hidden.state(ListingState.URGENTLY_UNPUBLISHED));
        reasons.put("archived", hidden -> hidden.state(ListingState.ARCHIVED));
        reasons.put("advertising not allowed", hidden -> hidden.e05(false, List.of("SUSPENDED"), true, true));
        reasons.put("unit not available", hidden -> hidden.units.availability(new UnitAvailabilityFacts(UNIT, "P101",
                "OCCUPIED", false)));
        reasons.put("confirmation too old", hidden -> hidden.confirmedBefore(NOW, 15));
        reasons.put("no publication row", PhotoCopyWorld::withoutPublication);
        reasons.put("no permission for its label", hidden -> hidden.permission(false, true));
        reasons.put("photo out of the revision", hidden -> hidden.photos.markRemoved(LISTING, 1, ReadyPhotos.photoId(1),
                "S1", NOW, null));
        return Map.copyOf(reasons);
    }

    private List<String> writes() {
        return world.calls.stream().filter(WRITES::contains).toList();
    }
}
