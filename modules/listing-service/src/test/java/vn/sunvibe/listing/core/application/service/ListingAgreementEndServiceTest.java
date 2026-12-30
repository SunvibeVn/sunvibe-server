package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.usecase.EndedListingsPage;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveRecord;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryAction;
import vn.sunvibe.listing.core.domain.model.listing.ListingPublication;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.PauseReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.PauseRecord;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.StopNote;
import vn.sunvibe.listing.core.domain.model.listing.TakedownReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.TakedownRecord;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.domain.repository.OpenStops;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.OneInstant;
import vn.sunvibe.listing.core.testsupport.RecordingEventOutboxPort;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;
import vn.sunvibe.shared.outbox.ListingChangedEvent;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CODE;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;

/**
 * The system archive over the in-memory listings and E05's stub (listing-publish US-9 AC-1; E06-S9 spec E06S9-D8, ST-5,
 * ST-16 unit half; plan E06S9-P6): under the row lock, only on a standing E05 answers ended, whatever made it end; no
 * actor, no note, the revisions not yet live cancelled, the open records kept, one write and one event; idempotent on a
 * stored archive; the unit's listings with one standings read; the job's page with the ended ids, the last id and
 * whether it was full.
 */
class ListingAgreementEndServiceTest {

    private static final String LISTING = "01JFQ9P0000000000000000001";
    private static final String UNIT = "01UNIT00000000000000000001";
    private static final String AGREEMENT = "01AGREEMENT000000000000001";
    private static final String SALE = "01SALE00000000000000000001";
    private static final long VERSION = 7L;
    private static final Instant NOW = Instant.parse("2026-11-30T03:00:00Z");
    private static final StopNote NOTE = StopNote.of("Ghi chú");

    private final InMemoryListingRepository listings = new InMemoryListingRepository();
    private final StubAdvertisingRightPort rights = new StubAdvertisingRightPort();
    private final RecordingEventOutboxPort events = new RecordingEventOutboxPort();
    private final AtomicInteger nextId = new AtomicInteger();
    private final ListingAgreementEndService service = new ListingAgreementEndService(listings, rights, events,
            () -> "01ID" + String.format("%022d", nextId.incrementAndGet()));

    @Test
    void archiveIfEnded_endedStanding_archivedBySystemOneEvent() {
        Listing listing = store(LISTING, AGREEMENT, ListingState.PUBLISHED, live(1), pending(2));
        listings.putPublication(ListingPublication.of(listing, live(1)).orElseThrow());
        ended(AGREEMENT, true);

        boolean archived = service.archiveIfEnded(LISTING, NOW);

        assertAll(
                () -> assertTrue(archived),
                () -> assertEquals(ListingState.ARCHIVED, listings.stored(LISTING).orElseThrow().state()),
                () -> assertEquals(ArchiveRecord.bySystem(LISTING, NOW, ListingState.PUBLISHED),
                        listings.archives().get(LISTING)),
                () -> assertEquals(List.of(RevisionStatus.LIVE, RevisionStatus.CANCELLED), statuses(LISTING)),
                () -> assertFalse(listings.publications().containsKey(LISTING)),
                () -> assertEquals(List.of(ListingHistoryAction.REVISION_CANCELLED_ON_ARCHIVE + " 2 null",
                        ListingHistoryAction.LISTING_ARCHIVED + " null null"), history()),
                () -> assertEquals(List.of(ListingChangedEvent.now(LISTING)), events.events()));
    }

    /** ST-5: whatever made it end (E05's final state is not read), a standing answered ended archives. */
    @Test
    void archiveIfEnded_anyEndedCause_archived() {
        store(LISTING, AGREEMENT, ListingState.PAUSED, live(1));
        listings.putOpenStops(LISTING, new OpenStops(openPause(LISTING), null));
        store("01JFQ9P0000000000000000002", "01AGREEMENT000000000000002", ListingState.UNPUBLISHED, pending(1));
        rights.standing(new AgreementStandingFacts(AGREEMENT, UNIT, "LONG_TERM_RENT", true, SALE));
        rights.standing(new AgreementStandingFacts("01AGREEMENT000000000000002", UNIT, "LONG_TERM_RENT", true, null));

        assertTrue(service.archiveIfEnded(LISTING, NOW));
        assertTrue(service.archiveIfEnded("01JFQ9P0000000000000000002", NOW));

        assertEquals(2, listings.archives().size());
    }

    /** E06S9-D8 step (3): a standing not ended, or no standing at all, stores nothing. */
    @Test
    void archiveIfEnded_notEndedOrNoStanding_nothingStored() {
        store(LISTING, AGREEMENT, ListingState.PUBLISHED, live(1), pending(2));
        store("01JFQ9P0000000000000000002", "01AGREEMENT000000000000002", ListingState.PUBLISHED, live(1));
        ended(AGREEMENT, false);

        assertFalse(service.archiveIfEnded(LISTING, NOW), "not ended");
        assertFalse(service.archiveIfEnded("01JFQ9P0000000000000000002", NOW), "no standing");

        assertNothingWritten();
    }

    /** E06S9-D8 step (4): a repeated delivery or a later run archives nothing twice. */
    @Test
    void archiveIfEnded_storedArchived_nothingTwice() {
        store(LISTING, AGREEMENT, ListingState.ARCHIVED, live(1));
        ended(AGREEMENT, true);

        assertFalse(service.archiveIfEnded(LISTING, NOW));

        assertNothingWritten();
    }

    @Test
    void archiveIfEnded_unknownListing_nothingRead() {
        ended(AGREEMENT, true);

        assertFalse(service.archiveIfEnded(LISTING, NOW));

        assertEquals(List.of("lockRow " + LISTING), listings.calls());
        assertEquals(List.of(), rights.calls());
    }

    /** E06S8-D4: records that do not belong to the stored state are a defect; nothing written. */
    @Test
    void archiveIfEnded_inconsistentRecords_illegalStateNothingWritten() {
        store(LISTING, AGREEMENT, ListingState.PUBLISHED, live(1));
        listings.putOpenStops(LISTING, new OpenStops(null, openTakedown(LISTING, ListingState.PUBLISHED)));
        ended(AGREEMENT, true);

        assertThrows(IllegalStateException.class, () -> service.archiveIfEnded(LISTING, NOW));

        assertNothingWritten();
    }

    /** E06S9-D8, plan E06S9-P12: the row lock first, then the row, the records, the working set and the one write. */
    @Test
    void archiveIfEnded_readOrder_lockFirst() {
        store(LISTING, AGREEMENT, ListingState.PUBLISHED, live(1));
        ended(AGREEMENT, true);

        service.archiveIfEnded(LISTING, NOW);

        assertEquals(List.of("lockRow " + LISTING, "findRow " + LISTING, "findOpenStops " + LISTING,
                "findForArchive " + LISTING, "update " + LISTING), listings.calls());
        assertEquals(List.of("standings " + List.of(AGREEMENT)), rights.calls());
    }

    /** E06S9-D5, D10: the archive of an urgently unpublished listing keeps its takedown and pause open. */
    @Test
    void archiveIfEnded_takenDown_takedownKeptOpen() {
        store(LISTING, AGREEMENT, ListingState.URGENTLY_UNPUBLISHED, live(1));
        OpenStops stops = new OpenStops(openPause(LISTING), openTakedown(LISTING, ListingState.PAUSED));
        listings.putOpenStops(LISTING, stops);
        ended(AGREEMENT, true);

        assertTrue(service.archiveIfEnded(LISTING, NOW));

        assertEquals(stops, listings.openStops(LISTING));
        assertEquals(ListingState.URGENTLY_UNPUBLISHED, listings.archives().get(LISTING).stateBefore());
    }

    /** E06S9-D8: the unit's unarchived listings, one standings read, the ended ones archived in id order. */
    @Test
    void archiveEndedOfUnit_endedOnly_idOrderCount() {
        store("01JFQ9P000000000000000000C", "01AGREEMENT00000000000000C", ListingState.PUBLISHED, live(1));
        store("01JFQ9P000000000000000000A", "01AGREEMENT00000000000000A", ListingState.PUBLISHED, live(1));
        store("01JFQ9P000000000000000000B", "01AGREEMENT00000000000000B", ListingState.UNPUBLISHED, pending(1));
        ended("01AGREEMENT00000000000000C", true);
        ended("01AGREEMENT00000000000000A", true);
        ended("01AGREEMENT00000000000000B", false);

        int archived = service.archiveEndedOfUnit(UNIT, NOW);

        assertAll(
                () -> assertEquals(2, archived),
                () -> assertEquals(1, rights.calls().size(), rights.calls().toString()),
                () -> assertEquals(List.of("update 01JFQ9P000000000000000000A", "update 01JFQ9P000000000000000000C"),
                        listings.calls().stream().filter(call -> call.startsWith("update ")).toList()),
                () -> assertEquals(ListingState.UNPUBLISHED,
                        listings.stored("01JFQ9P000000000000000000B").orElseThrow().state()),
                () -> assertEquals(2, events.events().size()));
    }

    @Test
    void archiveEndedOfUnit_noListing_noStandingsRead() {
        store(LISTING, AGREEMENT, ListingState.ARCHIVED, live(1));
        ended(AGREEMENT, true);

        assertEquals(0, service.archiveEndedOfUnit(UNIT, NOW));

        assertEquals(List.of(), rights.calls());
        assertNothingWritten();
    }

    /** E06S9-D9: a page's ended ids, the last id it read and whether it was full; the next page after that id. */
    @Test
    void endedAfter_page_endedIdsLastIdFull() {
        store("01JFQ9P000000000000000000A", "01AGREEMENT00000000000000A", ListingState.PUBLISHED, live(1));
        store("01JFQ9P000000000000000000B", "01AGREEMENT00000000000000B", ListingState.PUBLISHED, live(1));
        store("01JFQ9P000000000000000000C", "01AGREEMENT00000000000000C", ListingState.PAUSED, live(1));
        store("01JFQ9P000000000000000000D", "01AGREEMENT00000000000000D", ListingState.ARCHIVED, live(1));
        ended("01AGREEMENT00000000000000A", true);
        ended("01AGREEMENT00000000000000B", false);
        ended("01AGREEMENT00000000000000C", true);

        assertAll(
                () -> assertEquals(new EndedListingsPage(List.of("01JFQ9P000000000000000000A"),
                        "01JFQ9P000000000000000000B", true), service.endedAfter(null, 2, NOW)),
                () -> assertEquals(new EndedListingsPage(List.of("01JFQ9P000000000000000000C"),
                        "01JFQ9P000000000000000000C", false), service.endedAfter("01JFQ9P000000000000000000B", 2, NOW)),
                () -> assertEquals(new EndedListingsPage(List.of(), null, false),
                        service.endedAfter("01JFQ9P000000000000000000C", 2, NOW)));
        assertNothingWritten();
    }

    @Test
    void endedAfter_limitOutsideOneTo250_refused() {
        assertThrows(IllegalArgumentException.class, () -> service.endedAfter(null, 0, NOW));
        assertThrows(IllegalArgumentException.class, () -> service.endedAfter(null, 251, NOW));

        assertEquals(List.of(), listings.calls());
        assertEquals(List.of(), rights.calls());
    }

    /** brokerage-agreement E05-S12 spec S12-D10: the page is judged at the instant of the job's run. */
    @Test
    void endedAfter_instantGiven_passedToTheStandings() {
        store(LISTING, AGREEMENT, ListingState.PUBLISHED, live(1));
        ended(AGREEMENT, true);

        OneInstant.assertGiven("endedAfter", rights, NOW, () -> service.endedAfter(null, 2, NOW));
    }

    /** S12-D10: so are the archive of one listing and the archive of a unit's listings. */
    @Test
    void archive_instantGiven_passedToTheStandings() {
        store(LISTING, AGREEMENT, ListingState.PUBLISHED, live(1));
        ended(AGREEMENT, false);

        assertAll(
                () -> OneInstant.assertGiven("archiveIfEnded", rights, NOW, () -> service.archiveIfEnded(LISTING, NOW)),
                () -> OneInstant.assertGiven("archiveEndedOfUnit", rights, NOW,
                        () -> service.archiveEndedOfUnit(UNIT, NOW)));
    }

    private void assertNothingWritten() {
        assertAll(
                () -> assertFalse(listings.calls().stream().anyMatch(call -> call.startsWith("update ")),
                        listings.calls().toString()),
                () -> assertEquals(Map.of(), listings.archives()),
                () -> assertTrue(listings.writtenHistory().isEmpty()),
                () -> assertEquals(List.of(), events.events()));
    }

    private void ended(String agreementId, boolean ended) {
        rights.standing(new AgreementStandingFacts(agreementId, UNIT, "LONG_TERM_RENT", ended, SALE));
    }

    private Listing store(String listingId, String agreementId, ListingState state, ListingRevision... revisions) {
        Listing listing = Listing.load(listingId, CODE, UNIT, TransactionType.LONG_TERM_RENT, agreementId, state, SALE,
                CREATED, CREATED, VERSION, List.of(revisions));
        listings.put(listing);
        return listing;
    }

    private List<RevisionStatus> statuses(String listingId) {
        return listings.stored(listingId).orElseThrow().revisions().stream().map(ListingRevision::status).toList();
    }

    private List<String> history() {
        return listings.writtenHistory().stream()
                .map(entry -> entry.action() + " " + entry.revisionNoOrNull() + " " + entry.actorIdOrNull())
                .toList();
    }

    private static PauseRecord openPause(String listingId) {
        return PauseRecord.opened("P0", listingId, PauseReasonGroup.OTHER, NOTE, SALE, CREATED);
    }

    private static TakedownRecord openTakedown(String listingId, ListingState stateBefore) {
        return TakedownRecord.opened("T0", listingId, TakedownReasonGroup.COMPLAINT, NOTE, SALE, CREATED, stateBefore);
    }

    private static ListingRevision pending(int revisionNo) {
        return ListingRevision.load("R" + revisionNo, revisionNo, RevisionStatus.PENDING_REVIEW, SALE, CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), RevisionFixtures.unitSnapshot(),
                CREATED, SALE);
    }

    private static ListingRevision live(int revisionNo) {
        return ListingRevision.load("R" + revisionNo, revisionNo, RevisionStatus.LIVE, SALE, CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), RevisionFixtures.unitSnapshot(),
                CREATED, SALE, null, CREATED, null, true);
    }
}
