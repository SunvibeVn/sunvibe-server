package vn.sunvibe.listing.core.domain.model.listing;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CODE;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.NOW;

/**
 * The handling of the open takedown marks by an approval (listing-publish BR-12; E06-S9 spec E06S9-D11, D16; plan
 * E06S9-P3): after the decision, one handling per mark in the marks' order with the approved revision, the note, the
 * reviewer and the time, and one history entry with the revision number; called once, with marks of other listings, a
 * note and an actor, for a revision this command approved or put live.
 */
class ListingTakedownHandlingTest {

    private static final StopNote NOTE = StopNote.of("Đã xác minh với chủ nhà");

    @Test
    void handleTakedownMarks_afterApproval_oneHandlingPerMarkOneHistory() {
        Listing listing = pendingListing();
        listing.decide(2, RevisionDecision.approved("R2", 2, ReviewCheck.VERSION_1, "V1", NOW), "H1", "H0", NOW);

        listing.handleTakedownMarks(2, List.of(mark("T1", "L7"), mark("T2", "L8")), NOTE, "V1", "H2", NOW);

        assertAll(
                () -> assertEquals(List.of(new TakedownHandling("T1", "L1", 2, NOTE, "V1", NOW),
                        new TakedownHandling("T2", "L1", 2, NOTE, "V1", NOW)), listing.pendingHandlings()),
                () -> assertEquals(new ListingHistoryEntry("H2", ListingHistoryAction.TAKEDOWN_MARKS_HANDLED, 2, "V1",
                        NOW), listing.pendingHistory().getLast()),
                () -> assertEquals(2, listing.pendingHistory().size()),
                () -> assertEquals(1, listing.pendingRevisionChanges().size()));
    }

    @Test
    void handleTakedownMarks_emptyOwnMarkOrNotApproved_defect() {
        record Attempt(String name, int revisionNo, List<TakedownMark> marks, StopNote note, String actor) {
        }
        List<Attempt> attempts = new ArrayList<>(List.of(
                new Attempt("no mark", 2, List.of(), NOTE, "V1"),
                new Attempt("a mark of this listing", 2, List.of(mark("T1", "L1")), NOTE, "V1"),
                new Attempt("no note", 2, List.of(mark("T1", "L7")), null, "V1"),
                new Attempt("no actor", 2, List.of(mark("T1", "L7")), NOTE, null)));
        for (Attempt attempt : attempts) {
            Listing listing = pendingListing();
            listing.decide(2, RevisionDecision.approved("R2", 2, ReviewCheck.VERSION_1, "V1", NOW), "H1", "H0", NOW);

            assertThrows(IllegalArgumentException.class, () -> listing.handleTakedownMarks(attempt.revisionNo(),
                    attempt.marks(), attempt.note(), attempt.actor(), "H2", NOW), attempt.name());

            assertEquals(List.of(), listing.pendingHandlings(), attempt.name());
            assertEquals(1, listing.pendingHistory().size(), attempt.name());
        }
        Listing stillPending = pendingListing();

        assertThrows(IllegalArgumentException.class, () -> stillPending.handleTakedownMarks(2,
                List.of(mark("T1", "L7")), NOTE, "V1", "H2", NOW), "a revision not approved");

        assertEquals(List.of(), stillPending.pendingHandlings());
        assertEquals(List.of(), stillPending.pendingHistory());
    }

    @Test
    void handleTakedownMarks_twice_illegalState() {
        Listing listing = pendingListing();
        listing.decide(2, RevisionDecision.approved("R2", 2, ReviewCheck.VERSION_1, "V1", NOW), "H1", "H0", NOW);
        listing.handleTakedownMarks(2, List.of(mark("T1", "L7")), NOTE, "V1", "H2", NOW);

        assertThrows(IllegalStateException.class,
                () -> listing.handleTakedownMarks(2, List.of(mark("T2", "L8")), NOTE, "V1", "H3", NOW));

        assertEquals(1, listing.pendingHandlings().size());
        assertEquals(2, listing.pendingHistory().size());
    }

    private static TakedownMark mark(String takedownId, String listingId) {
        return new TakedownMark(takedownId, listingId, CODE, TakedownReasonGroup.COMPLAINT, StopNote.of("Khiếu nại"),
                "M1", CREATED);
    }

    /** A Published listing whose revision 2 waits for review beside the Live revision 1. */
    private static Listing pendingListing() {
        ListingRevision pending = ListingRevision.load("R2", 2, RevisionStatus.PENDING_REVIEW, "S1", CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), RevisionFixtures.unitSnapshot(),
                CREATED, "S1");
        ListingRevision live = ListingRevision.load("R1", 1, RevisionStatus.LIVE, "S1", CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), RevisionFixtures.unitSnapshot(),
                CREATED, "S1", null, CREATED, null);
        return Listing.loadForCommand("L1", CODE, "U1", TransactionType.LONG_TERM_RENT, "A1", ListingState.PUBLISHED,
                "S1", CREATED, CREATED, 7L, 2, List.of(pending, live));
    }
}
