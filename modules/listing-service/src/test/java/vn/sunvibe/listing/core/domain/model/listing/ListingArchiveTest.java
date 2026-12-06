package vn.sunvibe.listing.core.domain.model.listing;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.domain.exception.ListingStateException;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CODE;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.NOW;

/**
 * The archive transition of the aggregate (listing-publish US-9 AC-1, AC-2, BR-12; E06-S9 spec E06S9-D4, D5, D16, ST-1;
 * plan E06S9-P3): from each unarchived state, with its one archive record of the state left, the revisions not yet live
 * cancelled in number order with one history entry each, the publication row due for deletion, and one history entry
 * without a revision number; Live, Needs changes and Rejected revisions keep their status; a person's group with its
 * actor, the system's without one.
 */
class ListingArchiveTest {

    private static final StopNote NOTE = StopNote.of("Căn đã cho thuê");

    @Test
    void archive_fromEachUnarchivedState_archivedWithItsRecord() {
        for (ListingState state : List.of(ListingState.UNPUBLISHED, ListingState.PUBLISHED, ListingState.PAUSED,
                ListingState.URGENTLY_UNPUBLISHED)) {
            Listing listing = state == ListingState.UNPUBLISHED ? forCommand(state, 1) : forCommand(state, 1, live(1));

            listing.archive(ArchiveReasonGroup.UNIT_LET, NOTE, "S9", ids(), NOW);

            ArchiveRecord expected = new ArchiveRecord("L1", ArchiveReasonGroup.UNIT_LET, NOTE, "S9", NOW, state);
            assertAll(state.name(),
                    () -> assertEquals(ListingState.ARCHIVED, listing.state()),
                    () -> assertTrue(listing.stateChanged()),
                    () -> assertEquals(Optional.of(new StopChange.Archived(expected)), listing.pendingStopChange()),
                    () -> assertTrue(listing.publicationWriteDue()),
                    () -> assertEquals(Optional.empty(), listing.pendingPublication()),
                    () -> assertEquals(new ListingHistoryEntry("H1", ListingHistoryAction.LISTING_ARCHIVED, null, "S9",
                            NOW), listing.pendingHistory().getLast()),
                    () -> assertEquals(NOW, listing.updatedAt()));
        }
    }

    @Test
    void archive_draftPendingApproved_cancelledWithHistory() {
        Listing pendingSet = forCommand(ListingState.PUBLISHED, 3, pending(3), approved(2), live(1));
        Listing draftSet = forCommand(ListingState.PUBLISHED, 2, draft(2), live(1));

        pendingSet.archive(ArchiveReasonGroup.CREATED_IN_ERROR, null, "S9", ids(), NOW);
        draftSet.archive(ArchiveReasonGroup.CREATED_IN_ERROR, null, "S9", ids(), NOW);

        assertAll(
                () -> assertEquals(List.of(RevisionStatus.LIVE, RevisionStatus.CANCELLED, RevisionStatus.CANCELLED),
                        statuses(pendingSet)),
                () -> assertEquals(List.of(
                        new ListingHistoryEntry("H1", ListingHistoryAction.REVISION_CANCELLED_ON_ARCHIVE, 2, "S9", NOW),
                        new ListingHistoryEntry("H2", ListingHistoryAction.REVISION_CANCELLED_ON_ARCHIVE, 3, "S9", NOW),
                        new ListingHistoryEntry("H3", ListingHistoryAction.LISTING_ARCHIVED, null, "S9", NOW)),
                        pendingSet.pendingHistory()),
                () -> assertEquals(List.of(2, 3), changedNumbers(pendingSet)),
                () -> assertEquals(List.of(RevisionStatus.LIVE, RevisionStatus.CANCELLED), statuses(draftSet)),
                () -> assertEquals(List.of(
                        new ListingHistoryEntry("H1", ListingHistoryAction.REVISION_CANCELLED_ON_ARCHIVE, 2, "S9", NOW),
                        new ListingHistoryEntry("H2", ListingHistoryAction.LISTING_ARCHIVED, null, "S9", NOW)),
                        draftSet.pendingHistory()));
    }

    /** Review Focus 1: revision 2 waits Approved while revision 1 is Live. */
    @Test
    void archive_liveAndApprovedWaiting_approvedCancelledLiveKept() {
        Listing listing = forCommand(ListingState.PUBLISHED, 2, approved(2), live(1));

        listing.archive(ArchiveReasonGroup.ADVERTISING_ENDED, null, "S9", ids(), NOW);

        assertAll(
                () -> assertEquals(RevisionStatus.CANCELLED, listing.revision(2).orElseThrow().status()),
                () -> assertEquals(RevisionStatus.LIVE, listing.revision(1).orElseThrow().status()),
                () -> assertEquals(List.of(2), changedNumbers(listing)),
                () -> assertTrue(listing.publicationWriteDue()),
                () -> assertEquals(Optional.empty(), listing.pendingPublication()));
    }

    @Test
    void archive_needsChangesAndRejected_keepTheirStatus() {
        Listing listing = forCommand(ListingState.PUBLISHED, 3, decided(3, RevisionStatus.NEEDS_CHANGES),
                decided(2, RevisionStatus.REJECTED), live(1));

        listing.archive(ArchiveReasonGroup.OTHER, NOTE, "S9", ids(), NOW);

        assertAll(
                () -> assertEquals(List.of(RevisionStatus.LIVE, RevisionStatus.REJECTED, RevisionStatus.NEEDS_CHANGES),
                        statuses(listing)),
                () -> assertEquals(List.of(), listing.pendingRevisionChanges()),
                () -> assertEquals(List.of(new ListingHistoryEntry("H1", ListingHistoryAction.LISTING_ARCHIVED, null,
                        "S9", NOW)), listing.pendingHistory()));
    }

    @Test
    void archive_fromArchived_stateException() {
        Listing listing = forCommand(ListingState.ARCHIVED, 2, approved(2), live(1));

        assertThrows(ListingStateException.class,
                () -> listing.archive(ArchiveReasonGroup.UNIT_LET, NOTE, "S9", ids(), NOW));

        assertNothingPending(listing, ListingState.ARCHIVED);
        assertEquals(RevisionStatus.APPROVED, listing.revision(2).orElseThrow().status());
    }

    @Test
    void archive_personGroupWithoutActorOrSystemWithActor_defect() {
        record Attempt(String name, ArchiveReasonGroup group, StopNote note, String actor) {
        }
        for (Attempt attempt : List.of(new Attempt("person without actor", ArchiveReasonGroup.UNIT_LET, NOTE, null),
                new Attempt("system with actor", ArchiveReasonGroup.AGREEMENT_ENDED, null, "S9"),
                new Attempt("system with note", ArchiveReasonGroup.AGREEMENT_ENDED, NOTE, null))) {
            Listing listing = forCommand(ListingState.PUBLISHED, 2, approved(2), live(1));

            assertThrows(IllegalArgumentException.class,
                    () -> listing.archive(attempt.group(), attempt.note(), attempt.actor(), ids(), NOW), attempt.name());

            assertNothingPending(listing, ListingState.PUBLISHED);
            assertEquals(RevisionStatus.APPROVED, listing.revision(2).orElseThrow().status(), attempt.name());
            assertEquals(List.of(), listing.pendingRevisionChanges(), attempt.name());
        }
    }

    @Test
    void archive_afterAnotherStopChange_illegalState() {
        Listing listing = forCommand(ListingState.PUBLISHED, 1, live(1));
        listing.pause(PauseReasonGroup.OTHER, NOTE, "P1", "H0", "S9", NOW);

        assertThrows(IllegalStateException.class,
                () -> listing.archive(ArchiveReasonGroup.UNIT_LET, NOTE, "S9", ids(), NOW));

        assertEquals(ListingState.PAUSED, listing.state());
        assertEquals(1, listing.pendingHistory().size());
        assertTrue(listing.pendingStopChange().orElseThrow() instanceof StopChange.PauseOpened);
    }

    @Test
    void archive_bySystem_noActorAnywhere() {
        Listing listing = forCommand(ListingState.PUBLISHED, 2, approved(2), live(1));

        listing.archive(ArchiveReasonGroup.AGREEMENT_ENDED, null, null, ids(), NOW);

        assertAll(
                () -> assertEquals(Optional.of(new StopChange.Archived(ArchiveRecord.bySystem("L1", NOW,
                        ListingState.PUBLISHED))), listing.pendingStopChange()),
                () -> assertEquals(2, listing.pendingHistory().size()),
                () -> listing.pendingHistory().forEach(entry -> assertNull(entry.actorIdOrNull(), entry.toString())),
                () -> assertEquals(ListingHistoryAction.LISTING_ARCHIVED, listing.pendingHistory().getLast().action()));
    }

    private static void assertNothingPending(Listing listing, ListingState state) {
        assertAll(state.name(),
                () -> assertEquals(state, listing.state()),
                () -> assertEquals(Optional.empty(), listing.pendingStopChange()),
                () -> assertFalse(listing.publicationWriteDue()),
                () -> assertEquals(List.of(), listing.pendingHistory()));
    }

    private static List<RevisionStatus> statuses(Listing listing) {
        return listing.revisions().stream().map(ListingRevision::status).toList();
    }

    private static List<Integer> changedNumbers(Listing listing) {
        return listing.pendingRevisionChanges().stream().map(change -> change.revision().revisionNo()).toList();
    }

    /** History ids H1, H2, ... in the order the aggregate draws them. */
    private static Supplier<String> ids() {
        AtomicInteger next = new AtomicInteger();
        return () -> "H" + next.incrementAndGet();
    }

    private static Listing forCommand(ListingState state, int newestRevisionNo, ListingRevision... workingSet) {
        return Listing.loadForCommand("L1", CODE, "U1", TransactionType.LONG_TERM_RENT, "A1", state, "S1", CREATED,
                CREATED, 7L, newestRevisionNo, List.of(workingSet));
    }

    private static ListingRevision draft(int revisionNo) {
        return ListingRevision.load("R" + revisionNo, revisionNo, RevisionStatus.DRAFT, "S1", CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), null, null, null);
    }

    private static ListingRevision pending(int revisionNo) {
        return decided(revisionNo, RevisionStatus.PENDING_REVIEW);
    }

    private static ListingRevision approved(int revisionNo) {
        return decided(revisionNo, RevisionStatus.APPROVED);
    }

    /** A submitted revision in its full form at the status given. */
    private static ListingRevision decided(int revisionNo, RevisionStatus status) {
        return ListingRevision.load("R" + revisionNo, revisionNo, status, "S1", CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), RevisionFixtures.unitSnapshot(),
                CREATED, "S1");
    }

    private static ListingRevision live(int revisionNo) {
        return ListingRevision.load("R" + revisionNo, revisionNo, RevisionStatus.LIVE, "S1", CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), RevisionFixtures.unitSnapshot(),
                CREATED, "S1", null, CREATED, null);
    }
}
