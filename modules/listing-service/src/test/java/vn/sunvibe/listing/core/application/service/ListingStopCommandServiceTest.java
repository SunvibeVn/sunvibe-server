package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.security.access.AccessDeniedException;
import vn.sunvibe.listing.core.application.command.ListingArchiveCommand;
import vn.sunvibe.listing.core.application.command.ListingPauseCommand;
import vn.sunvibe.listing.core.application.command.ListingReinstateCommand;
import vn.sunvibe.listing.core.application.command.ListingResumeCommand;
import vn.sunvibe.listing.core.application.command.ListingTakedownCommand;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.exception.ListingRefusedException;
import vn.sunvibe.listing.core.application.exception.ReviewerNotIndependentException;
import vn.sunvibe.listing.core.application.query.ListingStateChangeResult;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingAnswerFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementTermsFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.exception.ListingChangedException;
import vn.sunvibe.listing.core.domain.exception.ListingStateException;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveRecord;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryAction;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.PauseReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.PauseRecord;
import vn.sunvibe.listing.core.domain.model.listing.ReviewIneligibility;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.StopChange;
import vn.sunvibe.listing.core.domain.model.listing.StopNote;
import vn.sunvibe.listing.core.domain.model.listing.TakedownReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.TakedownRecord;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.domain.repository.OpenStops;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.NoLockWaits;
import vn.sunvibe.listing.core.testsupport.OneInstant;
import vn.sunvibe.listing.core.testsupport.RacingStopsRepository;
import vn.sunvibe.listing.core.testsupport.RecordingEventOutboxPort;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;
import vn.sunvibe.listing.core.testsupport.StubUnitInventoryPort;
import vn.sunvibe.shared.outbox.ListingChangedEvent;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CODE;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;

/**
 * The four stop commands over the in-memory listings and E05's and property's stubs (listing-publish US-8 AC-1 to AC-5,
 * BR-12; E06-S8 spec E06S8-D2, D5, D6, D8 point 4, D9, D12; ST-4, ST-7, ST-11 unit halves, ST-19, ST-29): the records
 * read first, then the row, the standing and the working set on the caller's version, the invariant, the transition,
 * the independence, the lock and share lock of a return that may write a live row, the one write and the one event.
 * Pinned before listing-publish E06-S9 (spec section 8.1), which keeps these tests as they are but for the edits its
 * section 8.3 lists.
 */
class ListingStopCommandServiceTest {

    private static final String LISTING = "01JFQ9P0000000000000000001";
    private static final String UNKNOWN = "01JFQ9P0000000000000000009";
    private static final String AGREEMENT = "01AGREEMENT000000000000001";
    private static final String UNIT = "01UNIT00000000000000000001";
    private static final String SALE = "01SALE00000000000000000001";
    private static final String OTHER_SALE = "01SALE00000000000000000002";
    private static final String MANAGER = "01MANAGER00000000000000001";
    private static final String REVIEWER = "01REVIEWER0000000000000001";
    private static final String SECOND_REVIEWER = "01REVIEWER0000000000000002";
    private static final String ADMIN = "01ADMIN0000000000000000001";
    private static final long VERSION = 7L;
    private static final String NOTE = "Ghi chú của lệnh";
    private static final ListingViewer SALE_VIEWER = new ListingViewer(SALE, Set.of("ROLE_SALE"));
    private static final ListingViewer OTHER_SALE_VIEWER = new ListingViewer(OTHER_SALE, Set.of("ROLE_SALE"));
    private static final ListingViewer MANAGER_VIEWER = new ListingViewer(MANAGER,
            Set.of("ROLE_SALES_MANAGER", "ROLE_SALE_LEADER", "ROLE_SALE"));
    private static final ListingViewer REVIEWER_VIEWER = new ListingViewer(REVIEWER, Set.of("ROLE_LISTING_REVIEWER"));
    private static final ListingViewer SECOND_REVIEWER_VIEWER = new ListingViewer(SECOND_REVIEWER,
            Set.of("ROLE_LISTING_REVIEWER"));
    private static final ListingViewer ADMIN_VIEWER = new ListingViewer(ADMIN,
            Set.of("ROLE_ADMIN", "ROLE_SALES_MANAGER", "ROLE_SALE_LEADER", "ROLE_SALE"));

    private InMemoryListingRepository listings = new InMemoryListingRepository();
    private StubAdvertisingRightPort rights = new StubAdvertisingRightPort();
    private StubUnitInventoryPort units = new StubUnitInventoryPort();
    private RecordingEventOutboxPort events = new RecordingEventOutboxPort();
    private final AtomicInteger nextId = new AtomicInteger();

    private ListingStopCommandService service() {
        return new ListingStopCommandService(listings, rights, new DisplayConditionsAssembler(rights, units, listings),
                events, () -> "01ID" + String.format("%022d", nextId.incrementAndGet()),
                NoLockWaits.transaction(), new NoLockWaits());
    }

    @Test
    void pause_published_writtenWithOneEvent() {
        world(ListingState.PUBLISHED, OpenStops.NONE, live(1));

        ListingStateChangeResult result = service().pause(pause(VERSION), SALE_VIEWER);

        assertAll(
                () -> assertEquals(new ListingStateChangeResult(LISTING, ListingState.PAUSED, VERSION + 1, null), result),
                () -> assertEquals(ListingState.PAUSED, listings.stored(LISTING).orElseThrow().state()),
                () -> assertEquals(VERSION + 1, listings.stored(LISTING).orElseThrow().rowVersion()),
                () -> assertEquals(1, listings.stopWrites().size()),
                () -> assertEquals(PauseReasonGroup.CONTENT_EDIT, ((StopChange.PauseOpened) listings.stopWrites().getFirst())
                        .pause().reasonGroup()),
                () -> assertEquals(NOTE, listings.openStops(LISTING).pauseOrNull().note().text()),
                () -> assertEquals(SALE, listings.openStops(LISTING).pauseOrNull().pausedBy()),
                () -> assertEquals(List.of(ListingHistoryAction.LISTING_PAUSED + " null " + SALE), history()),
                () -> assertEquals(List.of(ListingChangedEvent.now(LISTING)), events.events()),
                () -> assertFalse(listings.calls().contains("lockRow " + LISTING)),
                () -> assertFalse(rights.calls().stream().anyMatch(call -> call.startsWith("answerUnderShareLock"))));
    }

    /** ST-4 (unit): the waiting Approved revision goes live on the resume when its conditions hold. */
    @Test
    void resume_approvedHolding_wentLive() {
        world(ListingState.PAUSED, new OpenStops(openPause(), null), live(1), approved(2));

        ListingStateChangeResult result = service().resume(resume(VERSION), MANAGER_VIEWER);

        assertAll(
                () -> assertEquals(new ListingStateChangeResult(LISTING, ListingState.PUBLISHED, VERSION + 1, 2), result),
                () -> assertEquals(List.of(RevisionStatus.REPLACED, RevisionStatus.LIVE), statuses()),
                () -> assertEquals(2, revisionNoOfPublication()),
                () -> assertEquals(List.of(ListingHistoryAction.LISTING_RESUMED + " null " + MANAGER,
                        ListingHistoryAction.REVISION_REPLACED + " 1 null",
                        ListingHistoryAction.REVISION_PUT_LIVE_ON_RESUME + " 2 null"), history()),
                () -> assertTrue(listings.calls().contains("lockRow " + LISTING)),
                () -> assertEquals(OpenStops.NONE, listings.openStops(LISTING)),
                () -> assertEquals(List.of(ListingChangedEvent.now(LISTING)), events.events()));
    }

    /** ST-4 (unit): a refused try is no error; the revision stays Approved and the Live revision's row is written. */
    @Test
    void resume_approvedNotHolding_staysApproved() {
        world(ListingState.PAUSED, new OpenStops(openPause(), null), live(1), approved(2));
        listings.putFreshness(LISTING, FreshnessSummary.none(), null);

        ListingStateChangeResult result = service().resume(resume(VERSION), SALE_VIEWER);

        assertAll(
                () -> assertEquals(new ListingStateChangeResult(LISTING, ListingState.PUBLISHED, VERSION + 1, null),
                        result),
                () -> assertEquals(List.of(RevisionStatus.LIVE, RevisionStatus.APPROVED), statuses()),
                () -> assertEquals(1, revisionNoOfPublication()),
                () -> assertEquals(List.of(ListingHistoryAction.LISTING_RESUMED + " null " + SALE), history()),
                () -> assertTrue(listings.calls().contains("lockRow " + LISTING)),
                () -> assertTrue(rights.calls().stream().anyMatch(call -> call.startsWith("answerUnderShareLock"))),
                () -> assertEquals(List.of(ListingChangedEvent.now(LISTING)), events.events()));
    }

    @Test
    void reinstate_toUnpublishedApprovedHolding_publishedWentLive() {
        world(ListingState.URGENTLY_UNPUBLISHED, new OpenStops(null, openTakedown(ListingState.UNPUBLISHED)),
                approved(1));

        ListingStateChangeResult result = service().reinstate(reinstate(VERSION), REVIEWER_VIEWER);

        assertAll(
                () -> assertEquals(new ListingStateChangeResult(LISTING, ListingState.PUBLISHED, VERSION + 1, 1), result),
                () -> assertEquals(List.of(RevisionStatus.LIVE), statuses()),
                () -> assertEquals(1, revisionNoOfPublication()),
                () -> assertEquals(List.of(ListingHistoryAction.LISTING_REINSTATED + " null " + REVIEWER,
                        ListingHistoryAction.REVISION_PUT_LIVE_ON_REINSTATEMENT + " 1 null"), history()),
                () -> assertEquals(OpenStops.NONE, listings.openStops(LISTING)),
                () -> assertTrue(listings.calls().contains("lockRow " + LISTING)),
                () -> assertEquals(List.of(ListingChangedEvent.now(LISTING)), events.events()));
    }

    @Test
    void reinstate_toPaused_noLockNoTry() {
        PauseRecord pause = openPause();
        world(ListingState.URGENTLY_UNPUBLISHED, new OpenStops(pause, openTakedown(ListingState.PAUSED)), live(1),
                approved(2));

        ListingStateChangeResult result = service().reinstate(reinstate(VERSION), ADMIN_VIEWER);

        assertAll(
                () -> assertEquals(new ListingStateChangeResult(LISTING, ListingState.PAUSED, VERSION + 1, null), result),
                () -> assertEquals(List.of(RevisionStatus.LIVE, RevisionStatus.APPROVED), statuses()),
                () -> assertEquals(new OpenStops(pause, null), listings.openStops(LISTING)),
                () -> assertFalse(listings.calls().contains("lockRow " + LISTING)),
                () -> assertFalse(listings.calls().contains("findFreshnessSummary " + LISTING)),
                () -> assertFalse(rights.calls().stream().anyMatch(call -> call.startsWith("answerUnderShareLock")
                        || call.startsWith("terms"))),
                () -> assertEquals(List.of(), units.calls()),
                () -> assertFalse(listings.publications().containsKey(LISTING)),
                () -> assertEquals(List.of(ListingChangedEvent.now(LISTING)), events.events()));
    }

    /** ST-7, ST-11 (unit): a standing E05 no longer returns reads as ended with no assignee. */
    @Test
    void noStanding_managerAndReviewerArchived_saleNotFound() {
        Map<String, Supplier<ListingStateChangeResult>> archived = new LinkedHashMap<>();
        archived.put("manager's urgent unpublish", () -> service().takeDown(takedown(VERSION), MANAGER_VIEWER));
        archived.put("reviewer's urgent unpublish", () -> service().takeDown(takedown(VERSION), REVIEWER_VIEWER));
        archived.put("manager's pause", () -> service().pause(pause(VERSION), MANAGER_VIEWER));
        archived.put("manager's resume", () -> service().resume(resume(VERSION), MANAGER_VIEWER));
        archived.put("reviewer's reinstatement", () -> service().reinstate(reinstate(VERSION), REVIEWER_VIEWER));
        archived.put("admin's reinstatement", () -> service().reinstate(reinstate(VERSION), ADMIN_VIEWER));

        for (Map.Entry<String, Supplier<ListingStateChangeResult>> command : archived.entrySet()) {
            world(ListingState.PUBLISHED, OpenStops.NONE, live(1));
            rights = new StubAdvertisingRightPort();
            assertEquals(ListingRefusedException.Reason.LISTING_ARCHIVED, assertThrows(ListingRefusedException.class,
                    () -> command.getValue().get(), command.getKey()).reason(), command.getKey());
            assertNothingWritten(command.getKey());
        }
        world(ListingState.PUBLISHED, OpenStops.NONE, live(1));
        rights = new StubAdvertisingRightPort();
        assertThrows(ListingNotFoundException.class, () -> service().pause(pause(VERSION), SALE_VIEWER));
        assertNothingWritten("the assigned SALE's pause");
    }

    /** E06S8-D12: AUTHOR then ASSIGNED_SALE, whatever roles; the urgent unpublisher and the waiting revision's authors may. */
    @Test
    void reinstate_independence_reasonsInOrder() {
        world(ListingState.URGENTLY_UNPUBLISHED, new OpenStops(null, openTakedown(ListingState.PUBLISHED)), live(1),
                approved(2));
        rights.standing(new AgreementStandingFacts(AGREEMENT, UNIT, "LONG_TERM_RENT", false, ADMIN));
        listings.putAuthors("R1", Set.of(ADMIN, SALE));

        assertEquals(List.of(ReviewIneligibility.AUTHOR, ReviewIneligibility.ASSIGNED_SALE),
                assertThrows(ReviewerNotIndependentException.class,
                        () -> service().reinstate(reinstate(VERSION), ADMIN_VIEWER)).reasons());
        assertNothingWritten("author and assignee");

        world(ListingState.URGENTLY_UNPUBLISHED, new OpenStops(null, openTakedown(ListingState.PUBLISHED)), live(1),
                approved(2));
        assertThrows(AccessDeniedException.class, () -> service().reinstate(reinstate(VERSION), SALE_VIEWER));
        assertEquals(List.of(), listings.calls());
        assertNothingWritten("the assigned SALE without the reviewer role");

        world(ListingState.URGENTLY_UNPUBLISHED, new OpenStops(null, openTakedown(ListingState.PUBLISHED)), live(1),
                approved(2));
        listings.putAuthors("R2", Set.of(REVIEWER));
        TakedownRecord byReviewer = TakedownRecord.opened("T0", LISTING, TakedownReasonGroup.COMPLAINT,
                StopNote.of(NOTE), REVIEWER, CREATED, ListingState.PUBLISHED);
        listings.putOpenStops(LISTING, new OpenStops(null, byReviewer));

        assertEquals(ListingState.PUBLISHED, service().reinstate(reinstate(VERSION), REVIEWER_VIEWER).state());
    }

    /** ST-19: another stop command commits right after the records are read: refused at the row's version, step (7). */
    @Test
    void race_changeAfterOpenStops_staleAtRow() {
        for (Race race : Race.values()) {
            raceWorld(race, RacingStopsRepository.After.OPEN_STOPS);

            assertThrows(ListingChangedException.class, () -> race.command(this), race.name());
            assertRaceOnlyWritten(race);
            assertEquals(1, count("findForPutLive "), race.name());
        }
    }

    /** ST-19: the change lands after the row: refused at the working set's version, step (8). */
    @Test
    void race_changeAfterRow_staleAtWorkingSet() {
        for (Race race : Race.values()) {
            raceWorld(race, RacingStopsRepository.After.ROW);

            assertThrows(ListingChangedException.class, () -> race.command(this), race.name());
            assertRaceOnlyWritten(race);
            assertEquals(2, count("findForPutLive "), race.name());
            assertEquals(1, count("update "), race.name());
        }
    }

    /** ST-19: the change lands after the working set: refused by the lock compare or the guarded write, never a 500. */
    @Test
    void race_changeAfterWorkingSet_staleAtWrite() {
        for (Race race : Race.values()) {
            raceWorld(race, RacingStopsRepository.After.WORKING_SET);

            assertThrows(ListingChangedException.class, () -> race.command(this), race.name());
            assertRaceOnlyWritten(race);
        }
    }

    /** E06S8-D4: an open takedown beside a Published listing read on the caller's version is a defect: 500. */
    @Test
    void brokenInvariant_atCallersVersion_illegalStateNothingWritten() {
        world(ListingState.PUBLISHED, new OpenStops(null, openTakedown(ListingState.PUBLISHED)), live(1));

        assertThrows(IllegalStateException.class, () -> service().pause(pause(VERSION), SALE_VIEWER));
        assertNothingWritten("broken invariant");
    }

    /** ST-29: of two adjacent failing steps, the earlier answers, for each command. */
    @Test
    void order_adjacentSteps_earlierAnswers() {
        Map<String, Executable> cases = new LinkedHashMap<>();
        cases.put("pause malformed id", () -> assertThrows(ListingNotFoundException.class,
                () -> service().pause(new ListingPauseCommand("not-an-id", VERSION, "OTHER", NOTE), SALE_VIEWER)));
        cases.put("resume unknown id", () -> assertThrows(ListingNotFoundException.class,
                () -> service().resume(new ListingResumeCommand(UNKNOWN, VERSION), SALE_VIEWER)));
        for (Command command : Command.values()) {
            cases.put(command + " scope before archived", () -> {
                world(ListingState.ARCHIVED, OpenStops.NONE, live(1));
                Class<? extends RuntimeException> expected = command == Command.REINSTATEMENT
                        ? AccessDeniedException.class : ListingNotFoundException.class;
                assertThrows(expected, () -> command.run(this, VERSION, OTHER_SALE_VIEWER));
            });
            cases.put(command + " archived before version", () -> {
                world(ListingState.ARCHIVED, OpenStops.NONE, live(1));
                assertEquals(ListingRefusedException.Reason.LISTING_ARCHIVED, assertThrows(
                        ListingRefusedException.class, () -> command.run(this, VERSION + 1, MANAGER_REVIEWER)).reason());
            });
            cases.put(command + " version before state", () -> {
                world(command.wrongState(), command.wrongStops(), live(1));
                assertThrows(ListingChangedException.class, () -> command.run(this, VERSION + 1, MANAGER_REVIEWER));
            });
            cases.put(command + " state", () -> {
                world(command.wrongState(), command.wrongStops(), live(1));
                assertThrows(ListingStateException.class, () -> command.run(this, VERSION, MANAGER_REVIEWER));
            });
        }
        cases.put("reinstatement state before independence", () -> {
            world(ListingState.PUBLISHED, OpenStops.NONE, live(1));
            rights.standing(new AgreementStandingFacts(AGREEMENT, UNIT, "LONG_TERM_RENT", false, ADMIN));
            listings.putAuthors("R1", Set.of(ADMIN));
            assertThrows(ListingStateException.class, () -> service().reinstate(reinstate(VERSION), ADMIN_VIEWER));
        });

        for (Map.Entry<String, Executable> check : cases.entrySet()) {
            world(ListingState.PUBLISHED, OpenStops.NONE, live(1));
            assertAll(check.getKey(), check.getValue(), () -> assertNothingWritten(check.getKey()));
        }
        world(ListingState.PUBLISHED, OpenStops.NONE, live(1));
        assertThrows(ListingNotFoundException.class,
                () -> service().pause(new ListingPauseCommand("not-an-id", VERSION, "OTHER", NOTE), SALE_VIEWER));
        assertEquals(List.of(), listings.calls(), "a malformed id reads nothing");
    }

    /** ST-2 (unit), E06S9-D5, D6: the assigned SALE archives from each unarchived state, in one write and one event. */
    @Test
    void archive_eachUnarchivedState_archivedOneWriteOneEvent() {
        Map<ListingState, OpenStops> states = new LinkedHashMap<>();
        states.put(ListingState.UNPUBLISHED, OpenStops.NONE);
        states.put(ListingState.PUBLISHED, OpenStops.NONE);
        states.put(ListingState.PAUSED, new OpenStops(openPause(), null));
        states.put(ListingState.URGENTLY_UNPUBLISHED, new OpenStops(null, openTakedown(ListingState.PUBLISHED)));

        for (Map.Entry<ListingState, OpenStops> state : states.entrySet()) {
            world(state.getKey(), state.getValue(), live(1));

            ListingStateChangeResult result = service().archive(archive(VERSION), SALE_VIEWER);

            ArchiveRecord record = ((StopChange.Archived) listings.stopWrites().getLast()).archive();
            assertAll(state.getKey().name(),
                    () -> assertEquals(new ListingStateChangeResult(LISTING, ListingState.ARCHIVED, VERSION + 1, null),
                            result),
                    () -> assertEquals(ListingState.ARCHIVED, listings.stored(LISTING).orElseThrow().state()),
                    () -> assertEquals(1, count("update ")),
                    () -> assertEquals(1, listings.stopWrites().size()),
                    () -> assertEquals(List.of(ArchiveReasonGroup.UNIT_LET.name(), NOTE, SALE, state.getKey().name()),
                            List.of(record.reasonGroup().name(), record.noteOrNull().text(), record.archivedByOrNull(),
                                    record.stateBefore().name())),
                    () -> assertEquals(record, listings.archives().get(LISTING)),
                    () -> assertEquals(List.of(ListingHistoryAction.LISTING_ARCHIVED + " null " + SALE), history()),
                    () -> assertEquals(List.of(ListingChangedEvent.now(LISTING)), events.events()),
                    () -> assertFalse(listings.calls().contains("lockRow " + LISTING)));
        }
    }

    /** E06S9-D2: a manager archives a listing whose basis lead another SALE holds. */
    @Test
    void archive_managerOnAnotherListing_archived() {
        world(ListingState.PUBLISHED, OpenStops.NONE, live(1), approved(2));

        ListingStateChangeResult result = service().archive(archive(VERSION), MANAGER_VIEWER);

        assertAll(
                () -> assertEquals(ListingState.ARCHIVED, result.state()),
                () -> assertEquals(MANAGER, listings.archives().get(LISTING).archivedByOrNull()),
                () -> assertEquals(List.of(RevisionStatus.LIVE, RevisionStatus.CANCELLED), statuses()));
    }

    /** ST-3 (unit), listing BR-5: another SALE, an unknown and a malformed id answer the one "not found". */
    @Test
    void archive_otherSaleUnknownOrMalformedId_oneNotFound() {
        world(ListingState.PUBLISHED, OpenStops.NONE, live(1));
        assertThrows(ListingNotFoundException.class, () -> service().archive(archive(VERSION), OTHER_SALE_VIEWER));
        assertNothingWritten("another SALE");

        world(ListingState.PUBLISHED, OpenStops.NONE, live(1));
        assertThrows(ListingNotFoundException.class, () -> service().archive(
                new ListingArchiveCommand(UNKNOWN, VERSION, "UNIT_LET", null), MANAGER_VIEWER));
        assertNothingWritten("an unknown id");

        world(ListingState.PUBLISHED, OpenStops.NONE, live(1));
        assertThrows(ListingNotFoundException.class, () -> service().archive(
                new ListingArchiveCommand("not-an-id", VERSION, "UNIT_LET", null), MANAGER_VIEWER));
        assertEquals(List.of(), listings.calls(), "a malformed id reads nothing");
    }

    /** ST-7 (unit), E06S9-D2: a standing E05 no longer returns reads as ended with no assignee. */
    @Test
    void archive_noStanding_managerArchivedSaleNotFound() {
        world(ListingState.PUBLISHED, OpenStops.NONE, live(1));
        rights = new StubAdvertisingRightPort();
        assertEquals(ListingRefusedException.Reason.LISTING_ARCHIVED, assertThrows(ListingRefusedException.class,
                () -> service().archive(archive(VERSION), MANAGER_VIEWER)).reason());
        assertNothingWritten("the manager's archive");

        world(ListingState.PUBLISHED, OpenStops.NONE, live(1));
        rights = new StubAdvertisingRightPort();
        assertThrows(ListingNotFoundException.class, () -> service().archive(archive(VERSION), SALE_VIEWER));
        assertNothingWritten("the assigned SALE's archive");
    }

    /** listing-publish US-9 AC-3: an archive stored or effective takes no second archive. */
    @Test
    void archive_archivedStoredOrEnded_listingArchivedNothingWritten() {
        world(ListingState.ARCHIVED, OpenStops.NONE, live(1));
        assertEquals(ListingRefusedException.Reason.LISTING_ARCHIVED, assertThrows(ListingRefusedException.class,
                () -> service().archive(archive(VERSION), SALE_VIEWER)).reason());
        assertNothingWritten("stored");

        world(ListingState.PUBLISHED, OpenStops.NONE, live(1));
        rights.standing(new AgreementStandingFacts(AGREEMENT, UNIT, "LONG_TERM_RENT", true, SALE));
        assertEquals(ListingRefusedException.Reason.LISTING_ARCHIVED, assertThrows(ListingRefusedException.class,
                () -> service().archive(archive(VERSION), SALE_VIEWER)).reason());
        assertNothingWritten("ended");
        assertEquals(Map.of(), listings.archives());
    }

    @Test
    void archive_staleVersion_concurrentNothingWritten() {
        world(ListingState.PUBLISHED, OpenStops.NONE, live(1));

        assertThrows(ListingChangedException.class, () -> service().archive(archive(VERSION + 1), SALE_VIEWER));

        assertNothingWritten("stale");
        assertEquals(0, count("findForArchive "));
    }

    /** E06S9-D7: a pause commits after the row was read: the working set's version refuses the archive. */
    @Test
    void archive_versionMovedBetweenReads_concurrent() {
        listings = new RacingStopsRepository(RacingStopsRepository.After.ROW,
                () -> byAnotherCaller(() -> service().pause(pause(VERSION), MANAGER_VIEWER)));
        rights = new StubAdvertisingRightPort();
        units = new StubUnitInventoryPort();
        events = new RecordingEventOutboxPort();
        store(ListingState.PUBLISHED, OpenStops.NONE, live(1));
        seedConditions();

        assertThrows(ListingChangedException.class, () -> service().archive(archive(VERSION), SALE_VIEWER));

        assertAll(
                () -> assertTrue(((RacingStopsRepository) listings).raced()),
                () -> assertEquals(ListingState.PAUSED, listings.stored(LISTING).orElseThrow().state()),
                () -> assertEquals(1, listings.stopWrites().size()),
                () -> assertTrue(listings.stopWrites().getFirst() instanceof StopChange.PauseOpened),
                () -> assertEquals(Map.of(), listings.archives()),
                () -> assertEquals(List.of(ListingChangedEvent.now(LISTING)), events.events()));
    }

    /** E06S8-D4: an open takedown beside a Published listing read on the caller's version is a defect: 500. */
    @Test
    void archive_inconsistentRecords_defectNothingWritten() {
        world(ListingState.PUBLISHED, new OpenStops(null, openTakedown(ListingState.PUBLISHED)), live(1));

        assertThrows(IllegalStateException.class, () -> service().archive(archive(VERSION), SALE_VIEWER));

        assertNothingWritten("broken invariant");
    }

    /** E06S9-D6: the open records, the row, the archive's working set, then the one write; no lock. */
    @Test
    void archive_readOrder_openStopsRowWorkingSet() {
        world(ListingState.PUBLISHED, OpenStops.NONE, live(1), approved(2));

        service().archive(archive(VERSION), SALE_VIEWER);

        assertEquals(List.of("findOpenStops " + LISTING, "findRow " + LISTING, "findForArchive " + LISTING,
                "update " + LISTING), listings.calls());
    }

    /** E06S9-D5, D10: the archive of an urgently unpublished listing keeps its takedown open, the unit's mark. */
    @Test
    void archive_takenDown_takedownKeptOpen() {
        TakedownRecord takedown = openTakedown(ListingState.PAUSED);
        PauseRecord pause = openPause();
        world(ListingState.URGENTLY_UNPUBLISHED, new OpenStops(pause, takedown), live(1));

        service().archive(archive(VERSION), MANAGER_VIEWER);

        assertAll(
                () -> assertEquals(new OpenStops(pause, takedown), listings.openStops(LISTING)),
                () -> assertEquals(ListingState.URGENTLY_UNPUBLISHED,
                        listings.archives().get(LISTING).stateBefore()));
    }

    /** E06S9-D3: a note of white space only is stored as none. */
    @Test
    void archive_blankNote_noneInTheRecord() {
        world(ListingState.PUBLISHED, OpenStops.NONE, live(1));

        service().archive(new ListingArchiveCommand(LISTING, VERSION, "OTHER", " \n\u00A0"), SALE_VIEWER);

        assertEquals(null, listings.archives().get(LISTING).noteOrNull());
    }

    /** E06S9-D15: the reinstatement checks the reviewer role first: 403 before any read, whatever the id. */
    @Test
    void reinstate_withoutReviewerRole_accessDeniedNothingRead() {
        for (String listingId : List.of(LISTING, "not-an-id", UNKNOWN)) {
            world(ListingState.URGENTLY_UNPUBLISHED, new OpenStops(null, openTakedown(ListingState.PUBLISHED)),
                    live(1));

            assertThrows(AccessDeniedException.class, () -> service().reinstate(
                    new ListingReinstateCommand(listingId, VERSION, NOTE), SALE_VIEWER), listingId);

            assertEquals(List.of(), listings.calls(), listingId);
            assertEquals(List.of(), rights.calls(), listingId);
        }
    }

    /**
     * brokerage-agreement E05-S12 spec S12-D10: a command asks E05 at its start, the resume and the reinstatement also
     * under the share lock of the agreement.
     */
    @Test
    void rightsPort_oneRequest_oneInstant() {
        assertAll(
                () -> {
                    world(ListingState.PUBLISHED, OpenStops.NONE, live(1));
                    OneInstant.assertOwn("pause", rights, () -> service().pause(pause(VERSION), SALE_VIEWER));
                },
                () -> {
                    world(ListingState.PAUSED, new OpenStops(openPause(), null), live(1), approved(2));
                    OneInstant.assertOwn("resume", rights, () -> service().resume(resume(VERSION), SALE_VIEWER));
                    assertAskedUnderShareLock();
                },
                () -> {
                    world(ListingState.PUBLISHED, OpenStops.NONE, live(1));
                    OneInstant.assertOwn("takeDown", rights, () -> service().takeDown(takedown(VERSION), SALE_VIEWER));
                },
                () -> {
                    world(ListingState.URGENTLY_UNPUBLISHED,
                            new OpenStops(null, openTakedown(ListingState.UNPUBLISHED)), approved(1));
                    OneInstant.assertOwn("reinstate", rights,
                            () -> service().reinstate(reinstate(VERSION), REVIEWER_VIEWER));
                    assertAskedUnderShareLock();
                },
                () -> {
                    world(ListingState.PUBLISHED, OpenStops.NONE, live(1));
                    OneInstant.assertOwn("archive", rights, () -> service().archive(archive(VERSION), SALE_VIEWER));
                });
    }

    private void assertAskedUnderShareLock() {
        assertTrue(rights.calls().stream().anyMatch(call -> call.startsWith("answerUnderShareLock")),
                rights.calls().toString());
    }

    private static ListingArchiveCommand archive(long version) {
        return new ListingArchiveCommand(LISTING, version, "UNIT_LET", NOTE);
    }

    /** A manager who also holds the reviewer role: inside the scope of every command. */
    private static final ListingViewer MANAGER_REVIEWER = new ListingViewer(MANAGER,
            Set.of("ROLE_SALES_MANAGER", "ROLE_SALE_LEADER", "ROLE_SALE", "ROLE_LISTING_REVIEWER"));

    /** The four commands, each with a state it does not apply to. */
    private enum Command {
        PAUSE(ListingState.UNPUBLISHED),
        RESUME(ListingState.PUBLISHED),
        TAKEDOWN(ListingState.URGENTLY_UNPUBLISHED),
        REINSTATEMENT(ListingState.PAUSED);

        private final ListingState wrongState;

        Command(ListingState wrongState) {
            this.wrongState = wrongState;
        }

        ListingState wrongState() {
            return wrongState;
        }

        /** The open records that belong with the wrong state, so the invariant holds and the state answers. */
        OpenStops wrongStops() {
            return switch (this) {
                case PAUSE, RESUME -> OpenStops.NONE;
                case TAKEDOWN -> new OpenStops(null, openTakedown(ListingState.PUBLISHED));
                case REINSTATEMENT -> new OpenStops(openPause(), null);
            };
        }

        ListingStateChangeResult run(ListingStopCommandServiceTest test, long version, ListingViewer viewer) {
            return switch (this) {
                case PAUSE -> test.service().pause(pause(version), viewer);
                case RESUME -> test.service().resume(resume(version), viewer);
                case TAKEDOWN -> test.service().takeDown(takedown(version), viewer);
                case REINSTATEMENT -> test.service().reinstate(reinstate(version), viewer);
            };
        }
    }

    /**
     * Per command, the world it applies to and the stop command that races it on the same state (plan Task A6): a pause
     * against an urgent unpublish, a resume against an urgent unpublish of the Paused listing, an urgent unpublish against
     * a pause, a reinstatement against a second reviewer's reinstatement.
     */
    private enum Race {
        PAUSE, RESUME, TAKEDOWN, REINSTATEMENT;

        void world(ListingStopCommandServiceTest test) {
            switch (this) {
                case PAUSE, TAKEDOWN -> test.store(ListingState.PUBLISHED, OpenStops.NONE, live(1));
                case RESUME -> test.store(ListingState.PAUSED, new OpenStops(openPause(), null), live(1));
                case REINSTATEMENT -> test.store(ListingState.URGENTLY_UNPUBLISHED,
                        new OpenStops(null, openTakedown(ListingState.PUBLISHED)), live(1));
            }
        }

        ListingStateChangeResult command(ListingStopCommandServiceTest test) {
            return switch (this) {
                case PAUSE -> test.service().pause(pause(VERSION), SALE_VIEWER);
                case RESUME -> test.service().resume(resume(VERSION), SALE_VIEWER);
                case TAKEDOWN -> test.service().takeDown(takedown(VERSION), SALE_VIEWER);
                case REINSTATEMENT -> test.service().reinstate(reinstate(VERSION), REVIEWER_VIEWER);
            };
        }

        void race(ListingStopCommandServiceTest test) {
            switch (this) {
                case PAUSE, RESUME -> test.service().takeDown(takedown(VERSION), MANAGER_VIEWER);
                case TAKEDOWN -> test.service().pause(pause(VERSION), MANAGER_VIEWER);
                case REINSTATEMENT -> test.service().reinstate(reinstate(VERSION), SECOND_REVIEWER_VIEWER);
            }
        }
    }

    /** On a thread of its own and to its end: a command begins its own transaction and runs in no other. */
    private static void byAnotherCaller(Runnable command) {
        CompletableFuture.runAsync(command).join();
    }

    private void raceWorld(Race race, RacingStopsRepository.After moment) {
        listings = new RacingStopsRepository(moment, () -> byAnotherCaller(() -> race.race(this)));
        rights = new StubAdvertisingRightPort();
        units = new StubUnitInventoryPort();
        events = new RecordingEventOutboxPort();
        race.world(this);
        seedConditions();
    }

    /** Only the race wrote: one stop change, one update applied and one event, none of the command under test. */
    private void assertRaceOnlyWritten(Race race) {
        assertAll(race.name(),
                () -> assertTrue(((RacingStopsRepository) listings).raced()),
                () -> assertEquals(1, listings.stopWrites().size()),
                () -> assertEquals(VERSION + 1, listings.stored(LISTING).orElseThrow().rowVersion()),
                () -> assertEquals(List.of(ListingChangedEvent.now(LISTING)), events.events()));
    }

    /**
     * A fresh world: the listing at version 7 in the state given with its open records and revisions; E05's standing
     * names {@code SALE}, allows with terms equal to the snapshot's; the unit available; a valid confirmation today.
     */
    private void world(ListingState state, OpenStops stops, ListingRevision... revisions) {
        listings = new InMemoryListingRepository();
        rights = new StubAdvertisingRightPort();
        units = new StubUnitInventoryPort();
        events = new RecordingEventOutboxPort();
        store(state, stops, revisions);
        seedConditions();
    }

    private void store(ListingState state, OpenStops stops, ListingRevision... revisions) {
        listings.put(Listing.load(LISTING, CODE, UNIT, TransactionType.LONG_TERM_RENT, AGREEMENT, state, SALE, CREATED,
                CREATED, VERSION, List.of(revisions)));
        listings.putOpenStops(LISTING, stops);
    }

    private void seedConditions() {
        listings.putFreshness(LISTING, new FreshnessSummary(FreshnessPolicy.today(Instant.now()), true), null);
        rights.standing(new AgreementStandingFacts(AGREEMENT, UNIT, "LONG_TERM_RENT", false, SALE));
        rights.answer(new AdvertisingAnswerFacts(UNIT, AGREEMENT, false, true, List.of()));
        rights.terms(UNIT, AGREEMENT, new AgreementTermsFacts(false, DisplayConditionsAssemblerTest.snapshotTerms(),
                null, null));
        units.availability(new UnitAvailabilityFacts(UNIT, "P101", "AVAILABLE", false));
    }

    private void assertNothingWritten(String label) {
        assertAll(label,
                () -> assertFalse(listings.calls().stream().anyMatch(call -> call.startsWith("update ")),
                        listings.calls().toString()),
                () -> assertTrue(listings.writtenHistory().isEmpty()),
                () -> assertEquals(List.of(), listings.stopWrites()),
                () -> assertEquals(List.of(), events.events()));
    }

    private long count(String prefix) {
        return listings.calls().stream().filter(call -> call.startsWith(prefix)).count();
    }

    private List<String> history() {
        return listings.writtenHistory().stream()
                .map(entry -> entry.action() + " " + entry.revisionNoOrNull() + " " + entry.actorIdOrNull())
                .toList();
    }

    private List<RevisionStatus> statuses() {
        return listings.stored(LISTING).orElseThrow().revisions().stream().map(ListingRevision::status).toList();
    }

    /** The revision number of the stored publication, read back through its title-free fields: its put-live time. */
    private int revisionNoOfPublication() {
        Instant wentLiveAt = listings.publications().get(LISTING).wentLiveAt();
        return listings.stored(LISTING).orElseThrow().revisions().stream()
                .filter(revision -> revision.status() == RevisionStatus.LIVE)
                .filter(revision -> wentLiveAt.equals(revision.wentLiveAtOrNull()))
                .findFirst().orElseThrow().revisionNo();
    }

    private static ListingPauseCommand pause(long version) {
        return new ListingPauseCommand(LISTING, version, "CONTENT_EDIT", NOTE);
    }

    private static ListingResumeCommand resume(long version) {
        return new ListingResumeCommand(LISTING, version);
    }

    private static ListingTakedownCommand takedown(long version) {
        return new ListingTakedownCommand(LISTING, version, "SUSPECTED_FRAUD", NOTE);
    }

    private static ListingReinstateCommand reinstate(long version) {
        return new ListingReinstateCommand(LISTING, version, NOTE);
    }

    private static PauseRecord openPause() {
        return PauseRecord.opened("P0", LISTING, PauseReasonGroup.OTHER, StopNote.of(NOTE), SALE, CREATED);
    }

    private static TakedownRecord openTakedown(ListingState stateBefore) {
        return TakedownRecord.opened("T0", LISTING, TakedownReasonGroup.COMPLAINT, StopNote.of(NOTE), MANAGER, CREATED,
                stateBefore);
    }

    private static ListingRevision approved(int revisionNo) {
        return ListingRevision.load("R" + revisionNo, revisionNo, RevisionStatus.APPROVED, SALE, CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), RevisionFixtures.unitSnapshot(),
                CREATED, SALE);
    }

    private static ListingRevision live(int revisionNo) {
        return ListingRevision.load("R" + revisionNo, revisionNo, RevisionStatus.LIVE, SALE, CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), RevisionFixtures.unitSnapshot(),
                CREATED, SALE, null, CREATED, null);
    }

    @Test
    void stopCommands_toString_namesNoGroupOrNote() {
        assertAll(
                () -> assertFalse(pause(VERSION).toString().contains(NOTE)),
                () -> assertFalse(pause(VERSION).toString().contains("CONTENT_EDIT")),
                () -> assertFalse(takedown(VERSION).toString().contains(NOTE)),
                () -> assertFalse(takedown(VERSION).toString().contains("SUSPECTED_FRAUD")),
                () -> assertFalse(reinstate(VERSION).toString().contains(NOTE)));
    }
}
