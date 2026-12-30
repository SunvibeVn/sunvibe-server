package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.ListingArchiveView;
import vn.sunvibe.listing.core.application.query.ListingStopsView;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveRecord;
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
import vn.sunvibe.listing.core.testsupport.OneInstant;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
    private static final Instant ARCHIVED_AT = CREATED.plusSeconds(180);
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

    /**
     * listing-publish E06-S9 spec E06S9-D12 answer 1: a stored archive with its record answers its group, note, stored
     * time, who (a person or the system) and the state it left; no hint.
     */
    @Test
    void archive_storedWithRecord_personAndSystem() {
        world(ListingState.ARCHIVED);
        listings.putArchive(LISTING, ArchiveRecord.byPerson(LISTING, ArchiveReasonGroup.UNIT_LET,
                StopNote.of("Căn đã cho thuê"), SALE, ARCHIVED_AT, ListingState.PAUSED));
        ListingArchiveView person = service().archive(LISTING, SALE_VIEWER);
        List<String> personCalls = listings.calls();
        world(ListingState.ARCHIVED);
        listings.putArchive(LISTING, ArchiveRecord.bySystem(LISTING, ARCHIVED_AT, ListingState.URGENTLY_UNPUBLISHED));
        ListingArchiveView system = service().archive(LISTING, REVIEWER_VIEWER);

        assertAll(
                () -> assertEquals(new ListingArchiveView(LISTING, true, ArchiveReasonGroup.UNIT_LET, "Căn đã cho thuê",
                        ARCHIVED_AT, false, ListingState.PAUSED, false), person),
                () -> assertEquals(new ListingArchiveView(LISTING, true, ArchiveReasonGroup.AGREEMENT_ENDED, null,
                        ARCHIVED_AT, true, ListingState.URGENTLY_UNPUBLISHED, false), system),
                () -> assertEquals(List.of("findRow " + LISTING, "findArchive " + LISTING), personCalls),
                () -> assertEquals(List.of("standings [" + AGREEMENT + "]"), rights.calls()),
                () -> assertFalse(person.toString().contains("cho thuê")),
                () -> assertFalse(person.toString().contains(SALE)));
    }

    /** E06S9-D12 answer 2: stored archived without a record (only SQL or a defect leaves it): every other field null. */
    @Test
    void archive_storedWithoutRecord_archivedEveryFieldNull() {
        world(ListingState.ARCHIVED);

        for (ListingViewer viewer : List.of(SALE_VIEWER, MANAGER_VIEWER, REVIEWER_VIEWER)) {
            assertEquals(ListingArchiveView.archivedWithoutRecord(LISTING), service().archive(LISTING, viewer),
                    viewer.userId());
        }
        assertEquals(new ListingArchiveView(LISTING, true, null, null, null, null, null, false),
                ListingArchiveView.archivedWithoutRecord(LISTING));
    }

    /**
     * E06S9-D12 answer 3: not stored archived while E05 answers the agreement ended (the effective archive): the system's
     * group, no time, no state left, no hint; no archive record read.
     */
    @Test
    void archive_effectiveEnded_agreementEndedNoTime() {
        world(ListingState.PUBLISHED);
        rights = new StubAdvertisingRightPort();
        rights.standing(new AgreementStandingFacts(AGREEMENT, UNIT, "LONG_TERM_RENT", true, SALE));

        ListingArchiveView view = service().archive(LISTING, SALE_VIEWER);

        assertAll(
                () -> assertEquals(new ListingArchiveView(LISTING, true, ArchiveReasonGroup.AGREEMENT_ENDED, null, null,
                        true, null, false), view),
                () -> assertEquals(List.of("findRow " + LISTING), listings.calls()));
    }

    /**
     * E06S9-D12 answer 4: no standing of the agreement: archived with every other field null for a manager, a reviewer
     * and an ADMIN; the SALE, who has no assignment without it, gets the one 404.
     */
    @Test
    void archive_noStanding_managerArchivedNullsSaleNotFound() {
        world(ListingState.PAUSED);
        rights = new StubAdvertisingRightPort();

        for (ListingViewer viewer : List.of(MANAGER_VIEWER, REVIEWER_VIEWER, ADMIN_VIEWER)) {
            assertEquals(ListingArchiveView.archivedWithoutRecord(LISTING), service().archive(LISTING, viewer),
                    viewer.userId());
        }
        assertThrows(ListingNotFoundException.class, () -> service().archive(LISTING, SALE_VIEWER));
    }

    /**
     * E06S9-D12 answer 5: not archived; the hint by mayArchive: the assigned SALE, a SALE_LEADER, a manager and an ADMIN
     * may, a LISTING_REVIEWER may not.
     */
    @Test
    void archive_unarchived_viewerMayArchiveForAssigneeAndManagerNotReviewer() {
        ListingViewer leader = new ListingViewer("01LEADER000000000000000001", Set.of("ROLE_SALE_LEADER", "ROLE_SALE"));
        for (ListingState state : List.of(ListingState.UNPUBLISHED, ListingState.PUBLISHED, ListingState.PAUSED,
                ListingState.URGENTLY_UNPUBLISHED)) {
            world(state);
            assertAll(state.name(),
                    () -> assertEquals(ListingArchiveView.unarchived(LISTING, true),
                            service().archive(LISTING, SALE_VIEWER)),
                    () -> assertTrue(service().archive(LISTING, leader).viewerMayArchive()),
                    () -> assertTrue(service().archive(LISTING, MANAGER_VIEWER).viewerMayArchive()),
                    () -> assertTrue(service().archive(LISTING, ADMIN_VIEWER).viewerMayArchive()),
                    () -> assertEquals(ListingArchiveView.unarchived(LISTING, false),
                            service().archive(LISTING, REVIEWER_VIEWER)));
        }
        assertEquals(new ListingArchiveView(LISTING, false, null, null, null, null, null, true),
                ListingArchiveView.unarchived(LISTING, true));
    }

    /** E06S9-D12: a malformed id reads nothing; an unknown id and another SALE's listing get the same 404. */
    @Test
    void archive_malformedUnknownOrOutOfScope_oneNotFound() {
        world(ListingState.ARCHIVED);
        listings.putArchive(LISTING, ArchiveRecord.bySystem(LISTING, ARCHIVED_AT, ListingState.PUBLISHED));

        assertThrows(ListingNotFoundException.class, () -> service().archive("not-an-id", MANAGER_VIEWER));
        assertThrows(ListingNotFoundException.class, () -> service().archive(null, MANAGER_VIEWER));
        List<String> afterMalformed = listings.calls();
        assertThrows(ListingNotFoundException.class,
                () -> service().archive("01JFQ9P0000000000000000009", MANAGER_VIEWER));
        assertThrows(ListingNotFoundException.class, () -> service().archive(LISTING,
                new ListingViewer("01SALE00000000000000000002", Set.of("ROLE_SALE"))));

        assertAll(
                () -> assertEquals(List.of(), afterMalformed, "a malformed id reads nothing"),
                () -> assertFalse(listings.calls().contains("findArchive " + LISTING), "no record read out of scope"));
    }

    /** E06S9-D12: the archive read is one REPEATABLE_READ read-only snapshot, as the stops read. */
    @Test
    void archive_transaction_repeatableReadReadOnly() throws NoSuchMethodException {
        Transactional transaction = AnnotatedElementUtils.findMergedAnnotation(
                ListingStopQueryService.class.getMethod("archive", String.class, ListingViewer.class),
                Transactional.class);

        assertNotNull(transaction);
        assertEquals(Isolation.REPEATABLE_READ, transaction.isolation());
        assertTrue(transaction.readOnly());
    }

    /** brokerage-agreement E05-S12 spec S12-D10: each of the two reads asks E05 at its start. */
    @Test
    void rightsPort_oneRequest_oneInstant() {
        world(ListingState.PUBLISHED);

        assertAll(
                () -> OneInstant.assertOwn("stops", rights, () -> service().stops(LISTING, SALE_VIEWER)),
                () -> OneInstant.assertOwn("archive", rights, () -> service().archive(LISTING, SALE_VIEWER)));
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
