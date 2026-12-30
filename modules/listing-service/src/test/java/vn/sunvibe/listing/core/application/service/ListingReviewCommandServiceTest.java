package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import vn.sunvibe.listing.core.application.command.RevisionDecisionCommand;
import vn.sunvibe.listing.core.application.command.UnitLocationOpenCommand;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.exception.ListingRefusedException;
import vn.sunvibe.listing.core.application.exception.ReviewerNotIndependentException;
import vn.sunvibe.listing.core.application.query.RevisionCommandResult;
import vn.sunvibe.listing.core.application.query.UnitLocationResult;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementTermsFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAddressFacts;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.exception.ListingChangedException;
import vn.sunvibe.listing.core.domain.exception.RevisionStateException;
import vn.sunvibe.listing.core.domain.model.listing.ChangeReason;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingAccessLog;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryAction;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.RejectionGroup;
import vn.sunvibe.listing.core.domain.model.listing.ReviewCheck;
import vn.sunvibe.listing.core.domain.model.listing.ReviewIneligibility;
import vn.sunvibe.listing.core.domain.model.listing.ReviewOutcome;
import vn.sunvibe.listing.core.domain.model.listing.RevisionDecision;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.StopNote;
import vn.sunvibe.listing.core.domain.model.listing.TakedownReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.TakedownRecord;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.testsupport.InMemoryListingAccessLogRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.NoLockWaits;
import vn.sunvibe.listing.core.testsupport.OneInstant;
import vn.sunvibe.listing.core.testsupport.RecordingEventOutboxPort;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;
import vn.sunvibe.listing.core.testsupport.StubUnitInventoryPort;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CODE;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;

/**
 * The review's commands over the in-memory listings and E05's and property's stubs (listing-publish US-4 AC-2 to AC-5;
 * E06-S4 spec sections 3.3, 3.4, E06S4-D3 to D9, D12, D20; plan E06S4-P1, P3, P6, P8; RV-2, RV-5, RV-7, RV-11 service
 * half): the checks of E06S4-D5 in order, the first failing one answering; the authors and the assigned Sale refusing a
 * reviewer whatever roles; the terms check of an approval only; the location answered and logged only to an eligible
 * reviewer; nothing written outside listing. Pinned before listing-publish E06-S9 (spec section 8.1), which keeps these
 * tests as they are but for the edits its section 8.3 lists.
 */
class ListingReviewCommandServiceTest {

    private static final String LISTING = "01LISTING00000000000000001";
    private static final String UNKNOWN = "01LISTING00000000000000009";
    private static final String AGREEMENT = "01AGREEMENT000000000000001";
    private static final String UNIT = "01UNIT00000000000000000001";
    private static final String SALE = "01SALE00000000000000000001";
    private static final String REVIEWER = "01REVIEWER0000000000000001";
    private static final long VERSION = 7L;
    private static final long LOG_ID = 7_301_234_567_890L;
    private static final ListingViewer REVIEWER_VIEWER = new ListingViewer(REVIEWER, Set.of("ROLE_LISTING_REVIEWER"));
    private static final ListingViewer ADMIN_VIEWER = new ListingViewer(REVIEWER, Set.of("ROLE_ADMIN",
            "ROLE_SALE_LEADER", "ROLE_SALES_MANAGER"));
    private static final String NOTE = "  Mô tả thiếu diện tích phòng.\r\n";

    private InMemoryListingRepository listings = new InMemoryListingRepository();
    private final InMemoryListingPhotoRepository photos = new InMemoryListingPhotoRepository();
    private final InMemoryListingAccessLogRepository accessLogs = new InMemoryListingAccessLogRepository();
    private StubAdvertisingRightPort rights = new StubAdvertisingRightPort();
    private final StubUnitInventoryPort units = new StubUnitInventoryPort();
    private final RecordingEventOutboxPort events = new RecordingEventOutboxPort();
    private final AtomicInteger nextId = new AtomicInteger();

    private ListingReviewCommandService service() {
        return new ListingReviewCommandService(listings, photos, accessLogs, rights, units,
                () -> "01ID" + String.format("%022d", nextId.incrementAndGet()), () -> LOG_ID,
                new DisplayConditionsAssembler(rights, units, listings), events,
                NoLockWaits.transaction());
    }

    @Test
    void decide_stepsInOrder_firstFailingAnswers() {
        Map<String, Executable> steps = new LinkedHashMap<>();
        Map<String, Class<? extends RuntimeException>> expected = new LinkedHashMap<>();
        // (3) an unknown listing, every later step broken too
        steps.put("listing", () -> {
            world(RevisionFixtures.withStatus(1, RevisionStatus.DRAFT), true, REVIEWER, Set.of(REVIEWER), false);
            service().decide(approve(UNKNOWN, 9, VERSION + 1), REVIEWER_VIEWER);
        });
        expected.put("listing", ListingNotFoundException.class);
        // (4) archived, the agreement ended; stale version, unknown revision, not pending, author, terms differ
        steps.put("archived", () -> {
            world(RevisionFixtures.withStatus(1, RevisionStatus.DRAFT), true, REVIEWER, Set.of(REVIEWER), false);
            service().decide(approve(LISTING, 9, VERSION + 1), REVIEWER_VIEWER);
        });
        expected.put("archived", ListingRefusedException.class);
        // (5) a stale data version; unknown revision, not pending, author, terms differ
        steps.put("version", () -> {
            world(RevisionFixtures.withStatus(1, RevisionStatus.DRAFT), false, REVIEWER, Set.of(REVIEWER), false);
            service().decide(approve(LISTING, 9, VERSION + 1), REVIEWER_VIEWER);
        });
        expected.put("version", ListingChangedException.class);
        // (6) an unknown revision number
        steps.put("revision", () -> {
            world(RevisionFixtures.withStatus(1, RevisionStatus.DRAFT), false, REVIEWER, Set.of(REVIEWER), false);
            service().decide(approve(LISTING, 9, VERSION), REVIEWER_VIEWER);
        });
        expected.put("revision", ListingNotFoundException.class);
        // (7) the revision not pending; author, assignee, terms differ
        steps.put("status", () -> {
            world(RevisionFixtures.withStatus(1, RevisionStatus.DRAFT), false, REVIEWER, Set.of(REVIEWER), false);
            service().decide(approve(LISTING, 1, VERSION), REVIEWER_VIEWER);
        });
        expected.put("status", RevisionStateException.class);
        // (8) the reviewer is an author and the assignee; terms differ
        steps.put("independence", () -> {
            world(RevisionFixtures.pending(1), false, REVIEWER, Set.of(REVIEWER), false);
            service().decide(approve(LISTING, 1, VERSION), REVIEWER_VIEWER);
        });
        expected.put("independence", ReviewerNotIndependentException.class);
        // (9) only the terms differ
        steps.put("terms", () -> {
            world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), false);
            service().decide(approve(LISTING, 1, VERSION), REVIEWER_VIEWER);
        });
        expected.put("terms", ListingRefusedException.class);

        for (Map.Entry<String, Executable> step : steps.entrySet()) {
            RuntimeException refused = assertThrows(expected.get(step.getKey()), step.getValue(), step.getKey());
            switch (step.getKey()) {
                case "archived" -> assertEquals(ListingRefusedException.Reason.LISTING_ARCHIVED,
                        ((ListingRefusedException) refused).reason());
                case "status" -> assertEquals(RevisionStateException.Reason.REVISION_NOT_PENDING,
                        ((RevisionStateException) refused).reason());
                case "independence" -> assertEquals(List.of(ReviewIneligibility.AUTHOR, ReviewIneligibility.ASSIGNED_SALE),
                        ((ReviewerNotIndependentException) refused).reasons());
                case "terms" -> assertEquals(ListingRefusedException.Reason.REVISION_TERMS_MISMATCH,
                        ((ListingRefusedException) refused).reason());
                default -> assertInstanceOf(expected.get(step.getKey()), refused);
            }
            assertTrue(listings.decisions().isEmpty(), step.getKey());
            assertFalse(listings.calls().stream().anyMatch(call -> call.startsWith("update")), step.getKey());
        }
    }

    @Test
    void decide_authorOrAssignee_reasonsInOrder() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(REVIEWER), true);
        assertEquals(List.of(ReviewIneligibility.AUTHOR), refusal(REVIEWER_VIEWER).reasons());

        world(RevisionFixtures.pending(1), false, REVIEWER, Set.of(SALE), true);
        assertEquals(List.of(ReviewIneligibility.ASSIGNED_SALE), refusal(REVIEWER_VIEWER).reasons());

        world(RevisionFixtures.pending(1), false, REVIEWER, Set.of(REVIEWER, SALE), true);
        assertEquals(List.of(ReviewIneligibility.AUTHOR, ReviewIneligibility.ASSIGNED_SALE),
                refusal(REVIEWER_VIEWER).reasons());
        assertTrue(listings.decisions().isEmpty());
    }

    @Test
    void decide_copySourceAuthor_refused() {
        // the authors statement follows the copy chain: the reviewer wrote the revision this one was copied from
        world(RevisionFixtures.pending(2), false, SALE, Set.of(SALE, REVIEWER), true);

        ReviewerNotIndependentException refused = assertThrows(ReviewerNotIndependentException.class,
                () -> service().decide(approve(LISTING, 2, VERSION), REVIEWER_VIEWER));

        assertEquals(List.of(ReviewIneligibility.AUTHOR), refused.reasons());
        assertTrue(listings.calls().contains("findAuthors [R2]"), listings.calls().toString());
    }

    @Test
    void decide_adminNeitherAuthorNorAssignee_approved() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);

        RevisionCommandResult result = service().decide(approve(LISTING, 1, VERSION), ADMIN_VIEWER);

        assertEquals(new RevisionCommandResult(LISTING, 1, RevisionStatus.APPROVED, VERSION + 1), result);
        assertEquals(RevisionStatus.APPROVED, listings.stored(LISTING).orElseThrow().revision(1).orElseThrow().status());
        assertEquals(1, listings.decisions().size());
        RevisionDecision decision = listings.decisions().getFirst();
        assertAll(
                () -> assertEquals("R1", decision.revisionId()),
                () -> assertEquals(ReviewOutcome.APPROVED, decision.outcome()),
                () -> assertEquals(REVIEWER, decision.decidedBy()),
                () -> assertEquals(2, decision.checklistVersionOrNull()));
        assertEquals(VERSION + 1, listings.stored(LISTING).orElseThrow().rowVersion());
    }

    @Test
    void decide_absentStanding_listingArchived() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);
        // E05 no longer returns the agreement's standing: read as ended (plan E06S4-P3)
        rights = new StubAdvertisingRightPort();
        rights.terms(UNIT, AGREEMENT, new AgreementTermsFacts(false, snapshotTerms(), null, null));

        ListingRefusedException refused = assertThrows(ListingRefusedException.class,
                () -> service().decide(approve(LISTING, 1, VERSION), REVIEWER_VIEWER));

        assertEquals(ListingRefusedException.Reason.LISTING_ARCHIVED, refused.reason());
    }

    @Test
    void decide_versionMovedBetweenReads_concurrentModification() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);
        Listing stored = listings.stored(LISTING).orElseThrow();
        listings = new InMemoryListingRepository() {
            @Override
            public Optional<Listing> findForReview(String listingId, int revisionNo) {
                // another command commits between the row read and the working set read
                moveVersion(listingId);
                return super.findForReview(listingId, revisionNo);
            }
        };
        listings.put(stored);

        assertThrows(ListingChangedException.class,
                () -> service().decide(approve(LISTING, 1, VERSION), REVIEWER_VIEWER));

        assertTrue(listings.decisions().isEmpty());
        assertEquals(RevisionStatus.PENDING_REVIEW,
                listings.stored(LISTING).orElseThrow().revision(1).orElseThrow().status());
    }

    /** SV-394, listing-publish BR-7: the lead goes to the reviewer while their decision waits for the listing's row. */
    @Test
    void decide_standing_askedOnceAfterTheRowLock() {
        for (RevisionDecisionCommand command : List.of(approve(LISTING, 1, VERSION),
                new RevisionDecisionCommand(LISTING, 1, VERSION, ReviewOutcome.NEEDS_CHANGES, List.of(),
                        List.of(ChangeReason.OTHER), null, NOTE))) {
            rights = new StubAdvertisingRightPort();
            world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);
            AtomicLong atTheLock = new AtomicLong(-1);
            atTheLock(false, () -> {
                atTheLock.set(standingsAsked());
                rights.standing(standing(false, REVIEWER));
            });

            ReviewerNotIndependentException refused = assertThrows(ReviewerNotIndependentException.class,
                    () -> service().decide(command, REVIEWER_VIEWER));

            assertAll(command.outcome().name(),
                    () -> assertEquals(List.of(ReviewIneligibility.ASSIGNED_SALE), refused.reasons()),
                    () -> assertEquals(0, atTheLock.get()),
                    () -> assertEquals(1, standingsAsked()),
                    this::assertNothingDecided);
        }
    }

    /** SV-394: without a row the agreement of the first read still says whether the listing is archived. */
    @Test
    void decide_rowGoneAtTheLock_archiveThenConcurrent() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);

        atTheLock(true, () -> rights.standing(standing(true, SALE)));
        assertArchived();
        assertNothingDecided();

        atTheLock(true, () -> rights.standing(standing(false, SALE)));
        assertThrows(ListingChangedException.class,
                () -> service().decide(approve(LISTING, 1, VERSION), REVIEWER_VIEWER));
        assertNothingDecided();
    }

    /** SV-394, listing-publish US-9 AC-3: a row that moved while the decision waited is read again. */
    @Test
    void decide_archivedWhileWaiting_archivedNotConcurrent() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);
        atTheLock(false, () -> listings.update(Listing.load(LISTING, CODE, UNIT, TransactionType.LONG_TERM_RENT, AGREEMENT,
                ListingState.ARCHIVED, SALE, CREATED, CREATED, VERSION, List.of(RevisionFixtures.pending(1)))));

        assertArchived();
        assertTrue(listings.decisions().isEmpty());
    }

    @Test
    void decide_approvalTermsEqualNeither_termsMismatchNothingWritten() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), false);

        ListingRefusedException refused = assertThrows(ListingRefusedException.class,
                () -> service().decide(approve(LISTING, 1, VERSION), REVIEWER_VIEWER));

        assertEquals(ListingRefusedException.Reason.REVISION_TERMS_MISMATCH, refused.reason());
        assertTrue(listings.decisions().isEmpty());
        assertFalse(listings.calls().stream().anyMatch(call -> call.startsWith("update")));
        assertEquals(VERSION, listings.stored(LISTING).orElseThrow().rowVersion());
    }

    @Test
    void decide_approvalNoE05Terms_termsMismatch() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), false);
        rights.terms(UNIT, AGREEMENT, (AgreementTermsFacts) null);

        ListingRefusedException refused = assertThrows(ListingRefusedException.class,
                () -> service().decide(approve(LISTING, 1, VERSION), REVIEWER_VIEWER));

        assertEquals(ListingRefusedException.Reason.REVISION_TERMS_MISMATCH, refused.reason());
    }

    @Test
    void decide_approvalEqualsPendingVersion_approved() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), false);
        rights.terms(UNIT, AGREEMENT, new AgreementTermsFacts(false, otherTerms(), LocalDate.parse("2026-12-01"),
                snapshotTerms()));

        RevisionCommandResult result = service().decide(approve(LISTING, 1, VERSION), REVIEWER_VIEWER);

        assertEquals(RevisionStatus.APPROVED, result.status());
    }

    @Test
    void decide_returnWithTermsMismatchReason_writtenWithoutTermsRead() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), false);

        RevisionCommandResult result = service().decide(new RevisionDecisionCommand(LISTING, 1, VERSION,
                ReviewOutcome.NEEDS_CHANGES, List.of(), List.of(ChangeReason.TERMS_MISMATCH), null, NOTE),
                REVIEWER_VIEWER);

        assertEquals(new RevisionCommandResult(LISTING, 1, RevisionStatus.NEEDS_CHANGES, VERSION + 1), result);
        RevisionDecision decision = listings.decisions().getFirst();
        assertEquals(List.of(ChangeReason.TERMS_MISMATCH), decision.changeReasons());
        assertEquals("Mô tả thiếu diện tích phòng.", decision.noteOrNull().text());
        assertFalse(rights.calls().stream().anyMatch(call -> call.startsWith("terms")), rights.calls().toString());
    }

    @Test
    void decide_neverWritesOutsideListing() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);

        service().decide(approve(LISTING, 1, VERSION), REVIEWER_VIEWER);
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);
        service().decide(new RevisionDecisionCommand(LISTING, 1, VERSION, ReviewOutcome.REJECTED, List.of(), List.of(),
                RejectionGroup.WRONG_UNIT, NOTE), REVIEWER_VIEWER);

        // listing-publish E06-S6 spec E06S6-D7: the approval's try reads E05 under its share lock and the availability
        assertTrue(rights.calls().stream().allMatch(call -> call.startsWith("standings") || call.startsWith("terms")
                || call.startsWith("answerUnderShareLock")), rights.calls().toString());
        assertTrue(units.calls().stream().allMatch(call -> call.startsWith("availability")), units.calls().toString());
        assertEquals(List.of(), accessLogs.recorded());
        assertEquals(ListingState.UNPUBLISHED, listings.stored(LISTING).orElseThrow().state());
        assertEquals(List.of(), events.events());
    }

    @Test
    void openUnitLocation_eligible_locationAndOneLog() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);
        units.address(new UnitAddressFacts(UNIT, "P101", "P101 · Floor 1", "12 Tran Phu", "Hai Chau"));
        Instant before = Instant.now();

        UnitLocationResult result = service().openUnitLocation(new UnitLocationOpenCommand(LISTING, 1),
                REVIEWER_VIEWER);

        Instant after = Instant.now();
        assertEquals(new UnitLocationResult("P101", "P101 · Floor 1", "12 Tran Phu", "Hai Chau"), result);
        assertEquals(1, accessLogs.recorded().size());
        ListingAccessLog log = accessLogs.recorded().getFirst();
        assertAll(
                () -> assertEquals(LOG_ID, log.id()),
                () -> assertEquals(REVIEWER, log.userId()),
                () -> assertEquals(LISTING, log.listingId()),
                () -> assertEquals(1, log.revisionNo()),
                () -> assertEquals(ListingAccessLog.UNIT_LOCATION_OPENED, log.action()),
                () -> assertFalse(log.accessedAt().isBefore(before.truncatedTo(java.time.temporal.ChronoUnit.MICROS))),
                () -> assertFalse(log.accessedAt().isAfter(after)));
        assertEquals(List.of("address " + UNIT), units.calls());
        assertEquals("UnitLocationResult[hidden]", result.toString());
    }

    @Test
    void openUnitLocation_notEligible_noLogNoAddressCall() {
        units.address(new UnitAddressFacts(UNIT, "P101", "P101 · Floor 1", "12 Tran Phu", "Hai Chau"));
        Map<String, Executable> cases = new LinkedHashMap<>();
        cases.put("author", () -> {
            world(RevisionFixtures.pending(1), false, SALE, Set.of(REVIEWER), true);
            assertEquals(List.of(ReviewIneligibility.AUTHOR), assertThrows(ReviewerNotIndependentException.class,
                    () -> service().openUnitLocation(new UnitLocationOpenCommand(LISTING, 1), REVIEWER_VIEWER))
                    .reasons());
        });
        cases.put("assignee", () -> {
            world(RevisionFixtures.pending(1), false, REVIEWER, Set.of(SALE), true);
            assertEquals(List.of(ReviewIneligibility.ASSIGNED_SALE), assertThrows(ReviewerNotIndependentException.class,
                    () -> service().openUnitLocation(new UnitLocationOpenCommand(LISTING, 1), ADMIN_VIEWER)).reasons());
        });
        cases.put("decided", () -> {
            world(RevisionFixtures.withStatus(1, RevisionStatus.NEEDS_CHANGES), false, SALE, Set.of(SALE), true);
            assertEquals(RevisionStateException.Reason.REVISION_NOT_PENDING, assertThrows(RevisionStateException.class,
                    () -> service().openUnitLocation(new UnitLocationOpenCommand(LISTING, 1), REVIEWER_VIEWER))
                    .reason());
        });
        cases.put("archived", () -> {
            world(RevisionFixtures.pending(1), true, SALE, Set.of(SALE), true);
            assertEquals(ListingRefusedException.Reason.LISTING_ARCHIVED, assertThrows(ListingRefusedException.class,
                    () -> service().openUnitLocation(new UnitLocationOpenCommand(LISTING, 1), REVIEWER_VIEWER))
                    .reason());
        });
        cases.put("unknown revision", () -> {
            world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);
            assertThrows(ListingNotFoundException.class,
                    () -> service().openUnitLocation(new UnitLocationOpenCommand(LISTING, 2), REVIEWER_VIEWER));
        });

        for (Map.Entry<String, Executable> refusal : cases.entrySet()) {
            assertAll(refusal.getKey(), refusal.getValue());
        }

        assertEquals(List.of(), accessLogs.recorded());
        assertEquals(List.of(), units.calls());
    }

    @Test
    void openUnitLocation_unitUnknownToProperty_illegalStateNoLog() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);

        assertThrows(IllegalStateException.class,
                () -> service().openUnitLocation(new UnitLocationOpenCommand(LISTING, 1), REVIEWER_VIEWER));

        assertEquals(List.of(), accessLogs.recorded());
        assertEquals(List.of("address " + UNIT), units.calls());
    }

    /**
     * Pin P-14 of listing-publish E06-S6 (spec section 8): the location is answered only after its access log row is
     * recorded (listing-publish BR-17); a log that fails answers no location and records nothing.
     */
    @Test
    void openUnitLocation_accessLogFails_noLocationNothingRecorded() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);
        units.address(new UnitAddressFacts(UNIT, "P101", "P101 · Floor 1", "12 Tran Phu", "Hai Chau"));
        RuntimeException thrown = new RuntimeException("the access log is unavailable");
        InMemoryListingAccessLogRepository failingLogs = new InMemoryListingAccessLogRepository() {
            @Override
            public void record(ListingAccessLog log) {
                throw thrown;
            }
        };
        ListingReviewCommandService service = new ListingReviewCommandService(listings, photos, failingLogs, rights,
                units,
                () -> "01ID" + String.format("%022d", nextId.incrementAndGet()), () -> LOG_ID,
                new DisplayConditionsAssembler(rights, units, listings), events,
                NoLockWaits.transaction());

        assertSame(thrown, assertThrows(RuntimeException.class,
                () -> service.openUnitLocation(new UnitLocationOpenCommand(LISTING, 1), REVIEWER_VIEWER)));

        assertEquals(List.of(), failingLogs.recorded());
    }

    /**
     * listing-publish E06-S9 spec E06S9-D11 (BR-12): an approval of a listing whose unit and mode hold an open mark,
     * without a handling reason: 409 TAKEDOWN_HANDLING_MISMATCH REQUIRED, nothing written.
     */
    @Test
    void decide_approvalWithMarksWithoutHandling_mismatchRequiredNothingWritten() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);
        mark(1);

        ListingRefusedException refused = assertThrows(ListingRefusedException.class,
                () -> service().decide(approve(LISTING, 1, VERSION), REVIEWER_VIEWER));

        assertHandlingMismatch(refused, ListingRefusedException.HandlingEntry.REQUIRED);
    }

    /**
     * E06S9-D11, D16: an approval with one mark and a handling reason: approved, one handling row with the normalized
     * note, the reviewer and the revision, and one history entry TAKEDOWN_MARKS_HANDLED after the decision's.
     */
    @Test
    void decide_approvalWithMarkAndHandling_handledOnceHistory() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);
        mark(1);

        RevisionCommandResult result = service().decide(approveHandling(" Đã xác minh "), REVIEWER_VIEWER);

        assertAll(
                () -> assertEquals(RevisionStatus.APPROVED, result.status()),
                () -> assertEquals(1, listings.decisions().size()),
                () -> assertEquals(List.of("T1 " + LISTING + " 1 Đã xác minh " + REVIEWER), handlings()),
                () -> assertEquals(ListingHistoryAction.TAKEDOWN_MARKS_HANDLED,
                        listings.writtenHistory().getLast().action()),
                () -> assertEquals(1, listings.writtenHistory().stream()
                        .filter(entry -> entry.action() == ListingHistoryAction.TAKEDOWN_MARKS_HANDLED).count()),
                () -> assertEquals(1, listings.writtenHistory().getLast().revisionNoOrNull()),
                () -> assertEquals(REVIEWER, listings.writtenHistory().getLast().actorIdOrNull()),
                () -> assertEquals(List.of(), listings.findOpenTakedownMarks(LISTING), "the mark is handled"));
    }

    /** E06S9-D11 ("blank is none"): a mark and a blank handling reason: REQUIRED, nothing written, never a 500. */
    @Test
    void decide_approvalMarksBlankHandling_mismatchRequired() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);
        mark(1);

        ListingRefusedException refused = assertThrows(ListingRefusedException.class,
                () -> service().decide(approveHandling(" \n "), REVIEWER_VIEWER));

        assertHandlingMismatch(refused, ListingRefusedException.HandlingEntry.REQUIRED);
    }

    /** E06S9-D11 ("blank is none"): no mark and a blank handling reason: approved as without one, no handling. */
    @Test
    void decide_approvalNoMarkBlankHandling_approved() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);

        RevisionCommandResult result = service().decide(approveHandling("  "), REVIEWER_VIEWER);

        assertAll(
                () -> assertEquals(RevisionStatus.APPROVED, result.status()),
                () -> assertEquals(List.of(), listings.handlings()),
                () -> assertTrue(listings.writtenHistory().stream()
                        .noneMatch(entry -> entry.action() == ListingHistoryAction.TAKEDOWN_MARKS_HANDLED)));
    }

    /** Review Focus 3 (E06S9-D11): two marks and one handling reason: one handling row each, the same note, in order. */
    @Test
    void decide_approvalTwoMarks_oneHandlingEach() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);
        mark(1);
        mark(2);

        service().decide(approveHandling("Đã xác minh"), REVIEWER_VIEWER);

        assertAll(
                () -> assertEquals(List.of("T2 " + LISTING + " 1 Đã xác minh " + REVIEWER,
                        "T1 " + LISTING + " 1 Đã xác minh " + REVIEWER), handlings()),
                () -> assertEquals(1, listings.writtenHistory().stream()
                        .filter(entry -> entry.action() == ListingHistoryAction.TAKEDOWN_MARKS_HANDLED).count()),
                () -> assertEquals(List.of(), listings.findOpenTakedownMarks(LISTING)));
    }

    /** E06S9-D11: no mark and a handling reason: 409 TAKEDOWN_HANDLING_MISMATCH NOT_EXPECTED, nothing written. */
    @Test
    void decide_approvalNoMarkWithHandling_mismatchNotExpected() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);

        ListingRefusedException refused = assertThrows(ListingRefusedException.class,
                () -> service().decide(approveHandling("Đã xác minh"), REVIEWER_VIEWER));

        assertHandlingMismatch(refused, ListingRefusedException.HandlingEntry.NOT_EXPECTED);
    }

    /** E06S9-D11 (US-4 AC-7): a return and a rejection read no mark and write no handling. */
    @Test
    void decide_returnOrRejection_readsNoMarkWritesNoHandling() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);
        mark(1);
        service().decide(new RevisionDecisionCommand(LISTING, 1, VERSION, ReviewOutcome.NEEDS_CHANGES, List.of(),
                List.of(ChangeReason.TERMS_MISMATCH), null, NOTE), REVIEWER_VIEWER);
        List<String> returnCalls = listings.calls();
        List<String> returnHandlings = handlings();
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);
        mark(1);
        service().decide(new RevisionDecisionCommand(LISTING, 1, VERSION, ReviewOutcome.REJECTED, List.of(), List.of(),
                RejectionGroup.WRONG_UNIT, NOTE), REVIEWER_VIEWER);

        assertAll(
                () -> assertEquals(List.of(), marksReads(returnCalls), "the return"),
                () -> assertEquals(List.of(), returnHandlings, "the return"),
                () -> assertEquals(List.of(), marksReads(listings.calls()), "the rejection"),
                () -> assertEquals(List.of(), handlings(), "the rejection"),
                () -> assertEquals(1, listings.decisions().size()));
    }

    /** E06S9-D11: the terms check answers first: its 409, and no mark read. */
    @Test
    void decide_termsMismatch_beforeMarks() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), false);
        mark(1);

        ListingRefusedException refused = assertThrows(ListingRefusedException.class,
                () -> service().decide(approve(LISTING, 1, VERSION), REVIEWER_VIEWER));

        assertAll(
                () -> assertEquals(ListingRefusedException.Reason.REVISION_TERMS_MISMATCH, refused.reason()),
                () -> assertEquals(List.of(), marksReads(listings.calls())));
    }

    /** E06S9-D11: an author is refused by the independence check before any mark is read. */
    @Test
    void decide_author_refusedBeforeMarks() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(REVIEWER), true);
        mark(1);

        assertThrows(ReviewerNotIndependentException.class,
                () -> service().decide(approveHandling("Đã xác minh"), REVIEWER_VIEWER));

        assertEquals(List.of(), marksReads(listings.calls()));
    }

    /** E06S9-D11: an approval reads the marks once, after the authors and before the one write. */
    @Test
    void decide_approval_marksReadOnceAfterTermsCheck() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);
        mark(1);

        service().decide(approveHandling("Đã xác minh"), REVIEWER_VIEWER);

        List<String> calls = listings.calls();
        int marks = calls.indexOf("findOpenTakedownMarks " + LISTING);
        assertAll(
                () -> assertEquals(List.of("findOpenTakedownMarks " + LISTING), marksReads(calls)),
                () -> assertTrue(marks > calls.indexOf("findAuthors [R1]"), calls.toString()),
                () -> assertTrue(marks < calls.indexOf(calls.stream().filter(call -> call.startsWith("update"))
                        .findFirst().orElseThrow()), calls.toString()),
                () -> assertTrue(rights.calls().stream().anyMatch(call -> call.startsWith("terms")),
                        rights.calls().toString()));
    }

    /**
     * brokerage-agreement E05-S12 spec S12-D10: the approval that tries to put the revision live asks E05 four times and
     * the opened location once, each command at one instant, its start.
     */
    @Test
    void rightsPort_oneRequest_oneInstant() {
        world(RevisionFixtures.pending(1), false, SALE, Set.of(SALE), true);
        units.address(new UnitAddressFacts(UNIT, "P101", "P101 · Floor 1", "12 Tran Phu", "Hai Chau"));

        assertAll(
                () -> OneInstant.assertOwn("openUnitLocation", rights,
                        () -> service().openUnitLocation(new UnitLocationOpenCommand(LISTING, 1), REVIEWER_VIEWER)),
                () -> OneInstant.assertOwn("decide", rights,
                        () -> service().decide(approve(LISTING, 1, VERSION), REVIEWER_VIEWER)));
        assertEquals(List.of("standings [" + AGREEMENT + "]", "standings [" + AGREEMENT + "]",
                "terms " + UNIT + " " + AGREEMENT, "answerUnderShareLock " + UNIT + " " + AGREEMENT,
                "terms " + UNIT + " " + AGREEMENT), rights.calls());
    }

    private void assertHandlingMismatch(ListingRefusedException refused, ListingRefusedException.HandlingEntry entry) {
        assertAll(
                () -> assertEquals(ListingRefusedException.Reason.TAKEDOWN_HANDLING_MISMATCH, refused.reason()),
                () -> assertEquals(entry, refused.handlingEntryOrNull()),
                () -> assertTrue(listings.decisions().isEmpty()),
                () -> assertEquals(List.of(), listings.handlings()),
                () -> assertFalse(listings.calls().stream().anyMatch(call -> call.startsWith("update"))),
                () -> assertEquals(VERSION, listings.stored(LISTING).orElseThrow().rowVersion()));
    }

    /**
     * An earlier listing {@code n} of the unit and mode, archived, created n hours before the listing, holding an open
     * takedown {@code T<n>} taken down n hours before it: one open mark of the listing.
     */
    private void mark(int n) {
        String earlier = "01EARLIER" + String.format("%017d", n);
        Instant created = CREATED.minusSeconds(7_200L * n);
        listings.put(Listing.load(earlier, ListingCode.of("TD-2345-67" + "ABCDEFGHJK".charAt(n) + "A"), UNIT,
                TransactionType.LONG_TERM_RENT, "01AGREEMENT" + String.format("%015d", 100 + n), ListingState.ARCHIVED,
                SALE, created, created, 3L, List.of(RevisionFixtures.withStatus(1, RevisionStatus.CANCELLED))));
        listings.putTakedown(TakedownRecord.opened("T" + n, earlier, TakedownReasonGroup.COMPLAINT,
                StopNote.of("Có khiếu nại"), SALE, CREATED.minusSeconds(3_600L * n), ListingState.PUBLISHED));
    }

    /** The handlings written as "takedown listing revision note handler". */
    private List<String> handlings() {
        return listings.handlings().stream().map(handling -> handling.takedownId() + " " + handling.listingId() + " "
                + handling.revisionNo() + " " + handling.note().text() + " " + handling.handledBy()).toList();
    }

    private static List<String> marksReads(List<String> calls) {
        return calls.stream().filter(call -> call.startsWith("findOpenTakedownMarks")).toList();
    }

    private static RevisionDecisionCommand approveHandling(String handlingNote) {
        return new RevisionDecisionCommand(LISTING, 1, VERSION, ReviewOutcome.APPROVED, ReviewCheck.VERSION_2, List.of(),
                null, null, handlingNote);
    }

    /** A 403 REVIEWER_NOT_INDEPENDENT of an approval by the reviewer. */
    private ReviewerNotIndependentException refusal(ListingViewer viewer) {
        return assertThrows(ReviewerNotIndependentException.class,
                () -> service().decide(approve(LISTING, 1, VERSION), viewer));
    }

    /**
     * A fresh world: the listing at row version 7 with the revision given, E05's standing (ended or not, with its
     * assignee), the revision's authors, and E05's terms equal to the snapshot's or not.
     */
    private void world(ListingRevision revision, boolean ended, String assignee, Set<String> authors,
                       boolean termsEqual) {
        listings = new InMemoryListingRepository();
        listings.put(listing(revision));
        listings.putAuthors(revision.id(), authors);
        rights.standing(new AgreementStandingFacts(AGREEMENT, UNIT, "LONG_TERM_RENT", ended, assignee));
        rights.terms(UNIT, AGREEMENT, new AgreementTermsFacts(false, termsEqual ? snapshotTerms() : otherTerms(), null,
                null));
    }

    /** The listing of the world, whose row lock waits while others commit; the row is gone behind it, or read as stored. */
    private void atTheLock(boolean rowGone, Runnable whileWaiting) {
        Listing stored = listings.stored(LISTING).orElseThrow();
        listings = new InMemoryListingRepository() {
            @Override
            protected Optional<Long> lockedVersion(String listingId) {
                whileWaiting.run();
                return rowGone ? Optional.empty() : super.lockedVersion(listingId);
            }
        };
        listings.put(stored);
        listings.putAuthors("R1", Set.of(SALE));
    }

    private static AgreementStandingFacts standing(boolean ended, String assignee) {
        return new AgreementStandingFacts(AGREEMENT, UNIT, "LONG_TERM_RENT", ended, assignee);
    }

    private long standingsAsked() {
        return rights.calls().stream().filter(call -> call.startsWith("standings")).count();
    }

    private void assertArchived() {
        assertEquals(ListingRefusedException.Reason.LISTING_ARCHIVED, assertThrows(ListingRefusedException.class,
                () -> service().decide(approve(LISTING, 1, VERSION), REVIEWER_VIEWER)).reason());
    }

    private void assertNothingDecided() {
        assertTrue(listings.decisions().isEmpty());
        assertFalse(listings.calls().stream().anyMatch(call -> call.startsWith("update")), listings.calls().toString());
        assertEquals(RevisionStatus.PENDING_REVIEW,
                listings.stored(LISTING).orElseThrow().revision(1).orElseThrow().status());
    }

    private static Listing listing(ListingRevision revision) {
        List<ListingRevision> revisions = new ArrayList<>();
        for (int number = 1; number < revision.revisionNo(); number++) {
            revisions.add(RevisionFixtures.withStatus(number, RevisionStatus.CANCELLED));
        }
        revisions.add(revision);
        return Listing.load(LISTING, CODE, UNIT, TransactionType.LONG_TERM_RENT, AGREEMENT, ListingState.UNPUBLISHED,
                SALE, CREATED, CREATED, VERSION, revisions);
    }

    private static RevisionDecisionCommand approve(String listingId, Integer revisionNo, long dataVersion) {
        return new RevisionDecisionCommand(listingId, revisionNo, dataVersion, ReviewOutcome.APPROVED,
                ReviewCheck.VERSION_2, List.of(), null, null);
    }

    /** E05's terms equal to RevisionFixtures.inEffectTerms(), as E05 sends them. */
    private static AgreementTermsFacts.Terms snapshotTerms() {
        return new AgreementTermsFacts.Terms(8_000_000L, "MONTHS", 2, null, 6, 1, List.of(
                new AgreementTermsFacts.Fee("Điện", "AMOUNT", 3_500L, "PER_KWH"),
                new AgreementTermsFacts.Fee("Internet", "INCLUDED", null, null),
                new AgreementTermsFacts.Fee("Nước", "PROVIDER_TARIFF", null, null)));
    }

    /** Terms whose rent differs from the snapshot's. */
    private static AgreementTermsFacts.Terms otherTerms() {
        return new AgreementTermsFacts.Terms(9_000_000L, "MONTHS", 2, null, 6, 1, List.of(
                new AgreementTermsFacts.Fee("Điện", "AMOUNT", 3_500L, "PER_KWH"),
                new AgreementTermsFacts.Fee("Internet", "INCLUDED", null, null),
                new AgreementTermsFacts.Fee("Nước", "PROVIDER_TARIFF", null, null)));
    }
}
