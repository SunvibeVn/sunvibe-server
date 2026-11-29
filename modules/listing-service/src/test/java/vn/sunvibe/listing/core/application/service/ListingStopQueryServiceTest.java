package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.ListingStopsView;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.PauseReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.PauseRecord;
import vn.sunvibe.listing.core.domain.model.listing.ReviewIneligibility;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.StopNote;
import vn.sunvibe.listing.core.domain.model.listing.TakedownReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.TakedownRecord;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.domain.repository.OpenStops;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;

import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CODE;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;

/**
 * The controls read of a listing's stops over the in-memory listings and E05's stub (listing-publish US-8 AC-1 to AC-4,
 * BR-17; E06-S8 spec E06S8-D2, D10, D12; ST-14 unit half): the scope of the listing read, the open records with their
 * notes and no user id, the live and approved numbers, the hints by state and role, and the reasons a viewer may not
 * reinstate, answered only for an urgently unpublished listing; an archived listing answers nothing more. Pinned before
 * listing-publish E06-S9 (spec section 8.1), which keeps these tests as they are but for the edits its section 8.3
 * lists.
 */
class ListingStopQueryServiceTest {

    private static final String LISTING = "01JFQ9P0000000000000000001";
    private static final String AGREEMENT = "01AGREEMENT000000000000001";
    private static final String UNIT = "01UNIT00000000000000000001";
    private static final String SALE = "01SALE00000000000000000001";
    private static final String MANAGER = "01MANAGER00000000000000001";
    private static final String REVIEWER = "01REVIEWER0000000000000001";
    private static final String ADMIN = "01ADMIN0000000000000000001";
    private static final long VERSION = 7L;
    private static final Instant PAUSED_AT = CREATED.plusSeconds(60);
    private static final Instant TAKEN_DOWN_AT = CREATED.plusSeconds(120);
    private static final ListingViewer SALE_VIEWER = new ListingViewer(SALE, Set.of("ROLE_SALE"));
    private static final ListingViewer MANAGER_VIEWER = new ListingViewer(MANAGER,
            Set.of("ROLE_SALES_MANAGER", "ROLE_SALE_LEADER", "ROLE_SALE"));
    private static final ListingViewer REVIEWER_VIEWER = new ListingViewer(REVIEWER, Set.of("ROLE_LISTING_REVIEWER"));
    private static final ListingViewer ADMIN_VIEWER = new ListingViewer(ADMIN,
            Set.of("ROLE_ADMIN", "ROLE_SALES_MANAGER", "ROLE_SALE_LEADER", "ROLE_SALE"));

    private InMemoryListingRepository listings = new InMemoryListingRepository();
    private StubAdvertisingRightPort rights = new StubAdvertisingRightPort();

    private ListingStopQueryService service() {
        return new ListingStopQueryService(listings, rights);
    }

    /** E06S8-D10: [pause, resume, take down, reinstate] per open state and viewer. */
    @Test
    void stops_hintsByStateAndRole() {
        assertHints(ListingState.UNPUBLISHED, SALE_VIEWER, false, false, true, false);
        assertHints(ListingState.PUBLISHED, SALE_VIEWER, true, false, true, false);
        assertHints(ListingState.PAUSED, SALE_VIEWER, false, true, true, false);
        assertHints(ListingState.URGENTLY_UNPUBLISHED, SALE_VIEWER, false, false, false, false);
        assertHints(ListingState.UNPUBLISHED, MANAGER_VIEWER, false, false, true, false);
        assertHints(ListingState.PUBLISHED, MANAGER_VIEWER, true, false, true, false);
        assertHints(ListingState.PAUSED, MANAGER_VIEWER, false, true, true, false);
        assertHints(ListingState.URGENTLY_UNPUBLISHED, MANAGER_VIEWER, false, false, false, false);
        assertHints(ListingState.UNPUBLISHED, REVIEWER_VIEWER, false, false, true, false);
        assertHints(ListingState.PUBLISHED, REVIEWER_VIEWER, false, false, true, false);
        assertHints(ListingState.PAUSED, REVIEWER_VIEWER, false, false, true, false);
        assertHints(ListingState.URGENTLY_UNPUBLISHED, REVIEWER_VIEWER, false, false, false, true);
    }

    /** E06S8-D12: the reasons only for an urgently unpublished listing, in contract order. */
    @Test
    void stops_reinstateReasons_onlyWhenUrgentlyUnpublished() {
        world(ListingState.URGENTLY_UNPUBLISHED);
        listings.putAuthors("R1", Set.of(SALE, REVIEWER));

        assertEquals(List.of(ReviewIneligibility.NOT_A_REVIEWER, ReviewIneligibility.AUTHOR,
                ReviewIneligibility.ASSIGNED_SALE), service().stops(LISTING, SALE_VIEWER).reinstateNotEligibleReasons());
        assertEquals(List.of(ReviewIneligibility.AUTHOR),
                service().stops(LISTING, REVIEWER_VIEWER).reinstateNotEligibleReasons());
        assertEquals(List.of(), service().stops(LISTING, new ListingViewer("01REVIEWER0000000000000002",
                Set.of("ROLE_LISTING_REVIEWER"))).reinstateNotEligibleReasons());
        for (ListingState state : List.of(ListingState.UNPUBLISHED, ListingState.PUBLISHED, ListingState.PAUSED)) {
            world(state);
            listings.putAuthors("R1", Set.of(SALE));
            assertEquals(List.of(), service().stops(LISTING, SALE_VIEWER).reinstateNotEligibleReasons(), state.name());
        }
    }

    /** ST-14 (unit): a standing E05 no longer returns reads as archived for every-listing roles; a SALE gets the 404. */
    @Test
    void stops_noStanding_archivedForManagerReviewerNotFoundForSale() {
        world(ListingState.PAUSED);
        rights = new StubAdvertisingRightPort();

        for (ListingViewer viewer : List.of(MANAGER_VIEWER, REVIEWER_VIEWER, ADMIN_VIEWER)) {
            ListingStopsView view = service().stops(LISTING, viewer);
            assertEquals(new ListingStopsView(LISTING, ListingState.ARCHIVED, VERSION, null, null, null, null, false,
                    false, false, false, List.of()), view, viewer.userId());
        }
        assertThrows(ListingNotFoundException.class, () -> service().stops(LISTING, SALE_VIEWER));
        assertThrows(ListingNotFoundException.class, () -> service().stops("not-an-id", MANAGER_VIEWER));
        assertThrows(ListingNotFoundException.class,
                () -> service().stops("01JFQ9P0000000000000000009", MANAGER_VIEWER));
    }

    /** E06S8-D12: an ADMIN who is the assignee may not reinstate, whatever roles. */
    @Test
    void stops_adminAssignee_onlyAssignedSaleReason() {
        world(ListingState.URGENTLY_UNPUBLISHED);
        rights.standing(new AgreementStandingFacts(AGREEMENT, UNIT, "LONG_TERM_RENT", false, ADMIN));

        ListingStopsView view = service().stops(LISTING, ADMIN_VIEWER);

        assertEquals(List.of(ReviewIneligibility.ASSIGNED_SALE), view.reinstateNotEligibleReasons());
        assertFalse(view.viewerMayReinstate());
    }

    /** E06S8-D10: the open records' groups, notes, times and state before, the revision numbers; no user id anywhere. */
    @Test
    void stops_records_answeredWithoutUserIds() {
        world(ListingState.URGENTLY_UNPUBLISHED);
        listings.putOpenStops(LISTING, new OpenStops(
                PauseRecord.opened("P1", LISTING, PauseReasonGroup.OWNER_DEFERRAL, StopNote.of("Chủ xin hoãn"), SALE,
                        PAUSED_AT),
                TakedownRecord.opened("T1", LISTING, TakedownReasonGroup.COMPLAINT, StopNote.of("Có khiếu nại"),
                        MANAGER, TAKEN_DOWN_AT, ListingState.PAUSED)));

        ListingStopsView view = service().stops(LISTING, MANAGER_VIEWER);

        assertAll(
                () -> assertEquals(new ListingStopsView.Pause(PauseReasonGroup.OWNER_DEFERRAL, "Chủ xin hoãn", PAUSED_AT),
                        view.pauseOrNull()),
                () -> assertEquals(new ListingStopsView.Takedown(TakedownReasonGroup.COMPLAINT, "Có khiếu nại",
                        TAKEN_DOWN_AT, ListingState.PAUSED), view.takedownOrNull()),
                () -> assertEquals(1, view.liveRevisionNoOrNull()),
                () -> assertEquals(2, view.approvedRevisionNoOrNull()),
                () -> assertEquals(ListingState.URGENTLY_UNPUBLISHED, view.state()),
                () -> assertEquals(VERSION, view.dataVersion()),
                () -> assertEquals(List.of("reasonGroup", "note", "pausedAt"), names(ListingStopsView.Pause.class)),
                () -> assertEquals(List.of("reasonGroup", "note", "takenDownAt", "stateBefore"),
                        names(ListingStopsView.Takedown.class)),
                () -> assertFalse(view.toString().contains("hoãn")),
                () -> assertFalse(view.toString().contains(SALE)),
                () -> assertFalse(view.toString().contains(MANAGER)));
        world(ListingState.PUBLISHED);
        ListingStopsView none = service().stops(LISTING, MANAGER_VIEWER);
        assertNull(none.pauseOrNull());
        assertNull(none.takedownOrNull());
    }

    private void assertHints(ListingState state, ListingViewer viewer, boolean pause, boolean resume, boolean takeDown,
                             boolean reinstate) {
        world(state);
        ListingStopsView view = service().stops(LISTING, viewer);
        assertEquals(List.of(pause, resume, takeDown, reinstate), List.of(view.viewerMayPause(), view.viewerMayResume(),
                view.viewerMayTakeDown(), view.viewerMayReinstate()), state + " " + viewer.userId());
    }

    /**
     * A fresh world: the listing at version 7 in the state given, its revision 1 Live and revision 2 Approved, and the
     * open records that belong with the state; E05's standing names {@code SALE}, not ended.
     */
    private void world(ListingState state) {
        listings = new InMemoryListingRepository();
        rights = new StubAdvertisingRightPort();
        listings.put(Listing.load(LISTING, CODE, UNIT, TransactionType.LONG_TERM_RENT, AGREEMENT, state, SALE, CREATED,
                CREATED, VERSION, List.of(revision(1, RevisionStatus.LIVE), revision(2, RevisionStatus.APPROVED))));
        PauseRecord pause = PauseRecord.opened("P0", LISTING, PauseReasonGroup.OTHER, StopNote.of("Tạm dừng"), SALE,
                PAUSED_AT);
        TakedownRecord takedown = TakedownRecord.opened("T0", LISTING, TakedownReasonGroup.SUSPECTED_FRAUD,
                StopNote.of("Gỡ khẩn"), MANAGER, TAKEN_DOWN_AT, ListingState.PUBLISHED);
        listings.putOpenStops(LISTING, switch (state) {
            case PAUSED -> new OpenStops(pause, null);
            case URGENTLY_UNPUBLISHED -> new OpenStops(null, takedown);
            default -> OpenStops.NONE;
        });
        rights.standing(new AgreementStandingFacts(AGREEMENT, UNIT, "LONG_TERM_RENT", false, SALE));
    }

    private static List<String> names(Class<? extends Record> type) {
        return Arrays.stream(type.getRecordComponents()).map(RecordComponent::getName).toList();
    }

    private static ListingRevision revision(int revisionNo, RevisionStatus status) {
        return status == RevisionStatus.LIVE
                ? ListingRevision.load("R" + revisionNo, revisionNo, status, SALE, CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), RevisionFixtures.unitSnapshot(),
                CREATED, SALE, null, CREATED, null)
                : ListingRevision.load("R" + revisionNo, revisionNo, status, SALE, CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), RevisionFixtures.unitSnapshot(),
                CREATED, SALE);
    }
}
