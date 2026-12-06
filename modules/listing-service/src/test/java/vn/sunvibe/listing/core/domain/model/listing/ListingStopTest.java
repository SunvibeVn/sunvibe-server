package vn.sunvibe.listing.core.domain.model.listing;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.domain.exception.ListingStateException;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CODE;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.NOW;

/**
 * The four stop transitions of the aggregate (listing-publish US-8 AC-1 to AC-5, BR-12; E06-S8 spec E06S8-D5, D6, D7,
 * D13, ST-16; plan E06S8-P3): each from its states only, with its one stop record change, the publication row it deletes
 * or writes, and one history entry with actor and time and no revision number; the tries of the resume and the
 * reinstatement name their own history action.
 */
class ListingStopTest {

    private static final StopNote NOTE = StopNote.of("Chủ nhà xin hoãn");
    private static final Instant PAUSED_AT = CREATED.plusSeconds(60);

    @Test
    void pause_published_pausedRecordAndRowDeleted() {
        Listing listing = forCommand(ListingState.PUBLISHED, 1, live(1));

        listing.pause(PauseReasonGroup.CONTENT_EDIT, NOTE, "P1", "H1", "S9", NOW);

        PauseRecord expected = PauseRecord.opened("P1", "L1", PauseReasonGroup.CONTENT_EDIT, NOTE, "S9", NOW);
        assertAll(
                () -> assertEquals(ListingState.PAUSED, listing.state()),
                () -> assertTrue(listing.stateChanged()),
                () -> assertEquals(Optional.of(new StopChange.PauseOpened(expected)), listing.pendingStopChange()),
                () -> assertTrue(listing.publicationWriteDue()),
                () -> assertEquals(Optional.empty(), listing.pendingPublication()),
                () -> assertEquals(List.of(new ListingHistoryEntry("H1", ListingHistoryAction.LISTING_PAUSED, null, "S9",
                        NOW)), listing.pendingHistory()),
                () -> assertEquals(List.of(), listing.pendingRevisionChanges()),
                () -> assertEquals(NOW, listing.updatedAt()));
    }

    @Test
    void pause_otherStates_refused() {
        for (ListingState state : List.of(ListingState.UNPUBLISHED, ListingState.PAUSED,
                ListingState.URGENTLY_UNPUBLISHED, ListingState.ARCHIVED)) {
            Listing listing = forCommand(state, 1, live(1));

            assertThrows(ListingStateException.class,
                    () -> listing.pause(PauseReasonGroup.OTHER, NOTE, "P1", "H1", "S9", NOW), state.name());
            assertNothingPending(listing, state);
        }
    }

    @Test
    void resume_paused_publishedLivePublication() {
        Listing listing = forCommand(ListingState.PAUSED, 1, live(1));
        PauseRecord open = openPause("L1");

        listing.resume(open, "H1", "M1", NOW);

        ListingRevision live = listing.revision(1).orElseThrow();
        assertAll(
                () -> assertEquals(ListingState.PUBLISHED, listing.state()),
                () -> assertTrue(listing.stateChanged()),
                () -> assertEquals(Optional.of(new StopChange.PauseClosed(open.resumed("M1", NOW))),
                        listing.pendingStopChange()),
                () -> assertTrue(listing.publicationWriteDue()),
                () -> assertEquals(ListingPublication.of(listing, live), listing.pendingPublication()),
                () -> assertEquals(CREATED, listing.pendingPublication().orElseThrow().wentLiveAt()),
                () -> assertEquals(List.of(new ListingHistoryEntry("H1", ListingHistoryAction.LISTING_RESUMED, null, "M1",
                        NOW)), listing.pendingHistory()),
                () -> assertEquals(List.of(), listing.pendingRevisionChanges()));
    }

    @Test
    void resume_otherStates_refused() {
        for (ListingState state : List.of(ListingState.UNPUBLISHED, ListingState.PUBLISHED,
                ListingState.URGENTLY_UNPUBLISHED, ListingState.ARCHIVED)) {
            Listing listing = forCommand(state, 1, live(1));

            assertThrows(ListingStateException.class, () -> listing.resume(openPause("L1"), "H1", "M1", NOW),
                    state.name());
            assertNothingPending(listing, state);
        }
    }

    @Test
    void resume_noLiveRevision_illegalState() {
        Listing listing = forCommand(ListingState.PAUSED, 1);

        assertThrows(IllegalStateException.class, () -> listing.resume(openPause("L1"), "H1", "M1", NOW));
    }

    @Test
    void resume_recordOfAnotherListingOrClosed_refused() {
        Listing listing = forCommand(ListingState.PAUSED, 1, live(1));

        assertThrows(IllegalArgumentException.class, () -> listing.resume(openPause("L2"), "H1", "M1", NOW));
        assertThrows(IllegalArgumentException.class,
                () -> listing.resume(openPause("L1").resumed("M0", NOW), "H1", "M1", NOW));
        assertThrows(IllegalArgumentException.class, () -> listing.resume(null, "H1", "M1", NOW));
        assertNothingPending(listing, ListingState.PAUSED);
    }

    @Test
    void takeDown_eachAllowedState_recordWithStateBefore() {
        for (ListingState state : List.of(ListingState.UNPUBLISHED, ListingState.PUBLISHED, ListingState.PAUSED)) {
            Listing listing = state == ListingState.UNPUBLISHED ? forCommand(state, 1) : forCommand(state, 1, live(1));

            listing.takeDown(TakedownReasonGroup.SUSPECTED_FRAUD, NOTE, "T1", "H1", "R9", NOW);

            TakedownRecord expected = TakedownRecord.opened("T1", "L1", TakedownReasonGroup.SUSPECTED_FRAUD, NOTE, "R9",
                    NOW, state);
            assertAll(state.name(),
                    () -> assertEquals(ListingState.URGENTLY_UNPUBLISHED, listing.state()),
                    () -> assertEquals(Optional.of(new StopChange.TakedownOpened(expected)), listing.pendingStopChange()),
                    () -> assertTrue(listing.publicationWriteDue()),
                    () -> assertEquals(Optional.empty(), listing.pendingPublication()),
                    () -> assertEquals(List.of(new ListingHistoryEntry("H1", ListingHistoryAction.LISTING_TAKEN_DOWN, null,
                            "R9", NOW)), listing.pendingHistory()),
                    () -> assertEquals(List.of(), listing.pendingRevisionChanges()));
        }
    }

    @Test
    void takeDown_urgentlyUnpublishedOrArchived_refused() {
        for (ListingState state : List.of(ListingState.URGENTLY_UNPUBLISHED, ListingState.ARCHIVED)) {
            Listing listing = forCommand(state, 1, live(1));

            assertThrows(ListingStateException.class,
                    () -> listing.takeDown(TakedownReasonGroup.COMPLAINT, NOTE, "T1", "H1", "R9", NOW), state.name());
            assertNothingPending(listing, state);
        }
    }

    @Test
    void reinstate_eachStateBefore_backWithItsWrites() {
        StopNote reinstatementNote = StopNote.of("Đã xác minh, đưa lại");
        Listing published = forCommand(ListingState.URGENTLY_UNPUBLISHED, 1, live(1));
        TakedownRecord fromPublished = openTakedown("L1", ListingState.PUBLISHED);

        published.reinstate(fromPublished, reinstatementNote, "H1", "R9", NOW);

        assertAll(
                () -> assertEquals(ListingState.PUBLISHED, published.state()),
                () -> assertEquals(Optional.of(new StopChange.TakedownClosed(fromPublished.reinstated("R9", NOW,
                        reinstatementNote))), published.pendingStopChange()),
                () -> assertTrue(published.publicationWriteDue()),
                () -> assertEquals(ListingPublication.of(published, published.revision(1).orElseThrow()),
                        published.pendingPublication()),
                () -> assertEquals(List.of(new ListingHistoryEntry("H1", ListingHistoryAction.LISTING_REINSTATED, null,
                        "R9", NOW)), published.pendingHistory()));
        for (ListingState back : List.of(ListingState.UNPUBLISHED, ListingState.PAUSED)) {
            Listing listing = back == ListingState.UNPUBLISHED
                    ? forCommand(ListingState.URGENTLY_UNPUBLISHED, 1)
                    : forCommand(ListingState.URGENTLY_UNPUBLISHED, 1, live(1));
            TakedownRecord open = openTakedown("L1", back);

            listing.reinstate(open, reinstatementNote, "H1", "R9", NOW);

            assertAll(back.name(),
                    () -> assertEquals(back, listing.state()),
                    () -> assertTrue(listing.stateChanged()),
                    () -> assertEquals(Optional.of(new StopChange.TakedownClosed(open.reinstated("R9", NOW,
                            reinstatementNote))), listing.pendingStopChange()),
                    () -> assertFalse(listing.publicationWriteDue()),
                    () -> assertEquals(Optional.empty(), listing.pendingPublication()),
                    () -> assertEquals(List.of(new ListingHistoryEntry("H1", ListingHistoryAction.LISTING_REINSTATED,
                            null, "R9", NOW)), listing.pendingHistory()));
        }
    }

    @Test
    void reinstate_otherStates_refused() {
        for (ListingState state : List.of(ListingState.UNPUBLISHED, ListingState.PUBLISHED, ListingState.PAUSED,
                ListingState.ARCHIVED)) {
            Listing listing = forCommand(state, 1, live(1));

            assertThrows(ListingStateException.class, () -> listing.reinstate(
                    openTakedown("L1", ListingState.PUBLISHED), NOTE, "H1", "R9", NOW), state.name());
            assertNothingPending(listing, state);
        }
        Listing listing = forCommand(ListingState.URGENTLY_UNPUBLISHED, 1, live(1));
        assertThrows(IllegalArgumentException.class,
                () -> listing.reinstate(openTakedown("L2", ListingState.PUBLISHED), NOTE, "H1", "R9", NOW));
        assertThrows(IllegalArgumentException.class, () -> listing.reinstate(null, NOTE, "H1", "R9", NOW));
        assertNothingPending(listing, ListingState.URGENTLY_UNPUBLISHED);
    }

    @Test
    void transition_twiceInOneCommand_illegalState() {
        Listing paused = forCommand(ListingState.PUBLISHED, 1, live(1));
        paused.pause(PauseReasonGroup.OTHER, NOTE, "P1", "H1", "S9", NOW);

        assertThrows(IllegalStateException.class,
                () -> paused.takeDown(TakedownReasonGroup.COMPLAINT, NOTE, "T1", "H2", "S9", NOW));

        Listing resumed = forCommand(ListingState.PAUSED, 1, live(1));
        resumed.resume(openPause("L1"), "H1", "M1", NOW);

        assertThrows(IllegalStateException.class,
                () -> resumed.pause(PauseReasonGroup.OTHER, NOTE, "P2", "H2", "M1", NOW));
        assertEquals(1, resumed.pendingHistory().size());
    }

    @Test
    void tryPutLive_resumeAndReinstatementMoments_theirActions() {
        Listing resumed = forCommand(ListingState.PAUSED, 2, live(1), approved(2));
        resumed.resume(openPause("L1"), "H1", "M1", NOW);

        List<DisplayReason> reasons = resumed.tryPutLive(2, holding(ListingState.PUBLISHED), PutLiveMoment.RESUME, null,
                NOW, "H2", "H3");

        ListingRevision wentLive = resumed.revision(2).orElseThrow();
        assertAll(
                () -> assertEquals(List.of(), reasons),
                () -> assertEquals(List.of(
                        new ListingHistoryEntry("H1", ListingHistoryAction.LISTING_RESUMED, null, "M1", NOW),
                        new ListingHistoryEntry("H2", ListingHistoryAction.REVISION_REPLACED, 1, null, NOW),
                        new ListingHistoryEntry("H3", ListingHistoryAction.REVISION_PUT_LIVE_ON_RESUME, 2, null, NOW)),
                        resumed.pendingHistory()),
                () -> assertEquals(ListingPublication.of(resumed, wentLive), resumed.pendingPublication()),
                () -> assertEquals(NOW, resumed.pendingPublication().orElseThrow().wentLiveAt()),
                () -> assertEquals(ListingState.PUBLISHED, resumed.state()));

        Listing reinstated = forCommand(ListingState.URGENTLY_UNPUBLISHED, 2, approved(2));
        reinstated.reinstate(openTakedown("L1", ListingState.UNPUBLISHED), NOTE, "H1", "R9", NOW);

        reinstated.tryPutLive(2, holding(ListingState.UNPUBLISHED), PutLiveMoment.REINSTATEMENT, null, NOW, "H2", "H3");

        assertAll(
                () -> assertEquals(ListingState.PUBLISHED, reinstated.state()),
                () -> assertEquals(List.of(
                        new ListingHistoryEntry("H1", ListingHistoryAction.LISTING_REINSTATED, null, "R9", NOW),
                        new ListingHistoryEntry("H3", ListingHistoryAction.REVISION_PUT_LIVE_ON_REINSTATEMENT, 2, null,
                                NOW)), reinstated.pendingHistory()),
                () -> assertTrue(reinstated.publicationWriteDue()),
                () -> assertEquals(Optional.of(new StopChange.TakedownClosed(openTakedown("L1", ListingState.UNPUBLISHED)
                        .reinstated("R9", NOW, NOTE))), reinstated.pendingStopChange()));
    }

    private static void assertNothingPending(Listing listing, ListingState state) {
        assertAll(state.name(),
                () -> assertEquals(state, listing.state()),
                () -> assertEquals(Optional.empty(), listing.pendingStopChange()),
                () -> assertFalse(listing.publicationWriteDue()),
                () -> assertEquals(List.of(), listing.pendingHistory()));
    }

    private static PauseRecord openPause(String listingId) {
        return PauseRecord.opened("P0", listingId, PauseReasonGroup.OWNER_DEFERRAL, NOTE, "S1", PAUSED_AT);
    }

    private static TakedownRecord openTakedown(String listingId, ListingState stateBefore) {
        return TakedownRecord.opened("T0", listingId, TakedownReasonGroup.COMPLAINT, NOTE, "M0", PAUSED_AT, stateBefore);
    }

    private static Listing forCommand(ListingState state, int newestRevisionNo, ListingRevision... workingSet) {
        return Listing.loadForCommand("L1", CODE, "U1", TransactionType.LONG_TERM_RENT, "A1", state, "S1", CREATED,
                CREATED, 7L, newestRevisionNo, List.of(workingSet));
    }

    /** An approved revision in its full form, with the in-effect terms snapshot. */
    private static ListingRevision approved(int revisionNo) {
        return ListingRevision.load("R" + revisionNo, revisionNo, RevisionStatus.APPROVED, "S1", CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), RevisionFixtures.unitSnapshot(),
                CREATED, "S1");
    }

    /** A live revision in its full form that went live at {@code CREATED}. */
    private static ListingRevision live(int revisionNo) {
        return ListingRevision.load("R" + revisionNo, revisionNo, RevisionStatus.LIVE, "S1", CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), RevisionFixtures.unitSnapshot(),
                CREATED, "S1", null, CREATED, null);
    }

    private static DisplayConditions holding(ListingState state) {
        return new DisplayConditions(state, false, true, List.of(), RevisionFixtures.inEffectTerms(),
                UnitAvailability.AVAILABLE, false, new FreshnessSummary(FreshnessPolicy.today(NOW), true));
    }
}
