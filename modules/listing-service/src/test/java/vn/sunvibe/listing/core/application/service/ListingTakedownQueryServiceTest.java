package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.EarlierListingsView;
import vn.sunvibe.listing.core.application.query.ListingArchiveView;
import vn.sunvibe.listing.core.application.query.TakedownMarksView;
import vn.sunvibe.listing.core.application.shared.external.account.StaffDirectoryPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAddressFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitInventoryPort;
import vn.sunvibe.listing.core.application.shared.external.property.UnitPlacementFacts;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveRecord;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.StopNote;
import vn.sunvibe.listing.core.domain.model.listing.TakedownHandling;
import vn.sunvibe.listing.core.domain.model.listing.TakedownReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.TakedownRecord;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.OneInstant;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;

/**
 * The takedown-mark and earlier-listing reads over the in-memory listings, E05's stub, a placement double and a recording
 * staff directory (listing-publish BR-7, BR-12, US-1 AC-6, US-4 AC-2; E06-S9 spec E06S9-D2, D10, D12, D13; ST-10, ST-11
 * unit halves; Review Focus 5): the scope of the listing read, the count for every reader and the details only for a
 * reader of reviews, the names by one directory call, the earlier listings and the property's other units within their
 * bounds, each archive by the archive read's rules, and no note or name in any text.
 */
class ListingTakedownQueryServiceTest {

    private static final String UNIT = "01UNIT00000000000000000000";
    private static final String PROPERTY = "01PROPERTY0000000000000001";
    private static final String OTHER_PROPERTY = "01PROPERTY0000000000000002";
    private static final String SALE = "01SALE00000000000000000001";
    private static final String MANAGER = "01MANAGER00000000000000001";
    private static final String REVIEWER = "01REVIEWER0000000000000001";
    private static final String NOTE = "Ghi chú riêng";
    private static final String NAME = "Nguyễn Văn A";
    private static final Instant ARCHIVED_AT = CREATED.plusSeconds(7_200);
    private static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final ListingViewer SALE_VIEWER = new ListingViewer(SALE, Set.of("ROLE_SALE"));
    private static final ListingViewer MANAGER_VIEWER = new ListingViewer(MANAGER,
            Set.of("ROLE_SALES_MANAGER", "ROLE_SALE_LEADER", "ROLE_SALE"));
    private static final ListingViewer REVIEWER_VIEWER = new ListingViewer(REVIEWER, Set.of("ROLE_LISTING_REVIEWER"));

    private final InMemoryListingRepository listings = new InMemoryListingRepository();
    private final StubAdvertisingRightPort rights = new StubAdvertisingRightPort();
    private final Placements units = new Placements();
    private final Map<String, String> names = new HashMap<>();
    private final List<List<String>> nameCalls = new ArrayList<>();
    private final StaffDirectoryPort staff = userIds -> {
        nameCalls.add(List.copyOf(userIds));
        Map<String, String> found = new HashMap<>();
        userIds.stream().filter(names::containsKey).forEach(id -> found.put(id, names.get(id)));
        return found;
    };

    private ListingTakedownQueryService service() {
        return new ListingTakedownQueryService(listings, rights, staff, units);
    }

    /** E06S9-D12: both reads are one REPEATABLE_READ read-only snapshot. */
    @Test
    void reads_transactions_repeatableReadReadOnly() throws NoSuchMethodException {
        for (String name : List.of("marks", "earlierListings")) {
            Method method = ListingTakedownQueryService.class.getMethod(name, String.class, ListingViewer.class);
            Transactional transaction = AnnotatedElementUtils.findMergedAnnotation(method, Transactional.class);
            assertNotNull(transaction, name);
            assertEquals(Isolation.REPEATABLE_READ, transaction.isolation(), name);
            assertTrue(transaction.readOnly(), name);
        }
    }

    /**
     * E06S9-D2 (US-1 AC-6, BR-7): the assigned SALE reads the count only and costs no name lookup; a reviewer and a manager
     * read each mark's code, group, note, time and the actor's name.
     */
    @Test
    void marks_saleCountOnly_reviewerAndManagerDetails() {
        String earlier = listing(1, UNIT, ListingState.ARCHIVED);
        String self = listing(2, UNIT, ListingState.UNPUBLISHED);
        TakedownRecord takedown = takedown("T1", earlier, 1, MANAGER, false);
        names.put(MANAGER, NAME);

        TakedownMarksView sale = service().marks(self, SALE_VIEWER);
        List<List<String>> afterSale = List.copyOf(nameCalls);
        TakedownMarksView reviewer = service().marks(self, REVIEWER_VIEWER);
        TakedownMarksView manager = service().marks(self, MANAGER_VIEWER);

        TakedownMarksView details = new TakedownMarksView(1, true, List.of(new TakedownMarksView.Mark(code(1),
                TakedownReasonGroup.COMPLAINT, NOTE, takedown.takenDownAt(), NAME)));
        assertAll(
                () -> assertEquals(new TakedownMarksView(1, false, List.of()), sale),
                () -> assertEquals(List.of(), afterSale, "no name lookup for the SALE"),
                () -> assertEquals(details, reviewer),
                () -> assertEquals(details, manager),
                () -> assertEquals(List.of(List.of(MANAGER), List.of(MANAGER)), nameCalls));
    }

    /** Review Focus 5 (E06S9-D13, D14): a takedown by a user the directory no longer names: the name is null, no id. */
    @Test
    void marks_actorWithoutName_nameNull() {
        String earlier = listing(1, UNIT, ListingState.ARCHIVED);
        String self = listing(2, UNIT, ListingState.UNPUBLISHED);
        takedown("T1", earlier, 1, MANAGER, false);

        TakedownMarksView view = service().marks(self, REVIEWER_VIEWER);

        assertAll(
                () -> assertEquals(1, view.marks().size()),
                () -> assertEquals(null, view.marks().getFirst().takenDownByNameOrNull()),
                () -> assertFalse(view.marks().getFirst().toString().contains(MANAGER)));
    }

    /** E06S9-D10: no open mark (a reinstated and a handled takedown mark nothing): zero, and no name lookup. */
    @Test
    void marks_noMark_zeroNoNameLookup() {
        String reinstated = listing(1, UNIT, ListingState.ARCHIVED);
        String handled = listing(2, UNIT, ListingState.ARCHIVED);
        String self = listing(3, UNIT, ListingState.UNPUBLISHED);
        takedown("T1", reinstated, 1, MANAGER, true);
        takedown("T2", handled, 2, MANAGER, false);
        listings.putHandling(new TakedownHandling("T2", id(9), 1, StopNote.of("Đã xác minh"), REVIEWER, ARCHIVED_AT));

        TakedownMarksView reviewer = service().marks(self, REVIEWER_VIEWER);
        TakedownMarksView sale = service().marks(self, SALE_VIEWER);

        assertAll(
                () -> assertEquals(0, reviewer.count()),
                () -> assertEquals(List.of(), reviewer.marks()),
                () -> assertEquals(new TakedownMarksView(0, false, List.of()), sale),
                () -> assertEquals(List.of(), nameCalls, "no name lookup"));
    }

    /** E06S9-D12: another SALE, a malformed and an unknown id get the one 404; no mark is read for them. */
    @Test
    void marks_outOfScopeMalformedUnknown_oneNotFound() {
        String earlier = listing(1, UNIT, ListingState.ARCHIVED);
        String self = listing(2, UNIT, ListingState.UNPUBLISHED);
        takedown("T1", earlier, 1, MANAGER, false);
        ListingViewer otherSale = new ListingViewer("01SALE00000000000000000002", Set.of("ROLE_SALE"));

        assertThrows(ListingNotFoundException.class, () -> service().marks("not-an-id", REVIEWER_VIEWER));
        List<String> afterMalformed = listings.calls();
        assertThrows(ListingNotFoundException.class, () -> service().marks(self, otherSale));
        assertThrows(ListingNotFoundException.class, () -> service().marks(id(99), REVIEWER_VIEWER));

        assertAll(
                () -> assertEquals(List.of(), afterMalformed, "a malformed id reads nothing"),
                () -> assertEquals(List.of(), listings.calls().stream()
                        .filter(call -> call.startsWith("findOpenTakedownMarks")).toList()),
                () -> assertEquals(List.of(), nameCalls));
    }

    /** E06S9-D12 (A-1): 21 earlier listings: the 20 newest, newest first, and hasMoreEarlier. */
    @Test
    void earlierListings_twentyOneEarlier_twentyAndHasMore() {
        IntStream.rangeClosed(1, 21).forEach(n -> listing(n, UNIT, ListingState.ARCHIVED));
        String self = listing(22, UNIT, ListingState.UNPUBLISHED);
        units.place(UNIT, "P100", PROPERTY);

        EarlierListingsView view = service().earlierListings(self, REVIEWER_VIEWER);

        assertAll(
                () -> assertEquals(IntStream.iterate(21, n -> n >= 2, n -> n - 1).mapToObj(n -> code(n)).toList(),
                        view.earlier().stream().map(EarlierListingsView.Entry::code).toList()),
                () -> assertTrue(view.hasMoreEarlier()),
                () -> assertEquals(List.of(), view.otherUnits()),
                () -> assertFalse(view.hasMoreOtherUnits()),
                () -> assertTrue(listings.calls().contains("findEarlierListings " + self + " 21")),
                () -> assertEquals(null, view.earlier().getFirst().unitCodeOrNull(), "the listing's own unit"));
    }

    /** E06S9-D12 (A-1): 11 takedowns of one earlier listing: the 10 newest, newest first, and moreTakedowns; 10: none. */
    @Test
    void earlierListings_elevenTakedowns_tenAndMoreTakedowns() {
        String eleven = listing(1, UNIT, ListingState.ARCHIVED);
        String ten = listing(2, UNIT, ListingState.ARCHIVED);
        String self = listing(3, UNIT, ListingState.UNPUBLISHED);
        List<TakedownRecord> elevenTakedowns = new ArrayList<>();
        for (int n = 1; n <= 11; n++) {
            elevenTakedowns.add(takedown("TA" + (10 + n), eleven, n, MANAGER, true));
        }
        for (int n = 1; n <= 10; n++) {
            takedown("TB" + (10 + n), ten, n, MANAGER, true);
        }
        names.put(MANAGER, NAME);

        EarlierListingsView view = service().earlierListings(self, REVIEWER_VIEWER);

        EarlierListingsView.Entry elevenEntry = view.earlier().get(1);
        EarlierListingsView.Entry tenEntry = view.earlier().get(0);
        List<EarlierListingsView.Takedown> newestTen = elevenTakedowns.reversed().subList(0, 10).stream()
                .map(record -> new EarlierListingsView.Takedown(TakedownReasonGroup.COMPLAINT, NOTE,
                        record.takenDownAt(), NAME, true, false))
                .toList();
        assertAll(
                () -> assertEquals(code(1), elevenEntry.code()),
                () -> assertEquals(newestTen, elevenEntry.takedowns()),
                () -> assertTrue(elevenEntry.moreTakedowns()),
                () -> assertEquals(10, tenEntry.takedowns().size()),
                () -> assertFalse(tenEntry.moreTakedowns()),
                () -> assertTrue(listings.calls().contains("findTakedowns " + List.of(ten, eleven) + " 11")));
    }

    /**
     * E06S9-D12 (b): 21 listings of the property's other units with an open takedown: the 20 with the newest ids, each
     * with its unit code, state and open takedown, and hasMoreOtherUnits.
     */
    @Test
    void earlierListings_twentyOneOtherUnits_twentyAndHasMore() {
        String self = listing(1, UNIT, ListingState.UNPUBLISHED);
        units.place(UNIT, "P100", PROPERTY);
        Map<Integer, TakedownRecord> open = new HashMap<>();
        for (int n = 2; n <= 22; n++) {
            units.place(unit(n), "P" + (100 + n), PROPERTY);
            open.put(n, takedown("T" + (100 + n), listing(n, unit(n), ListingState.URGENTLY_UNPUBLISHED), n, MANAGER,
                    false));
        }

        EarlierListingsView view = service().earlierListings(self, MANAGER_VIEWER);

        List<EarlierListingsView.Entry> expected = IntStream.iterate(22, n -> n >= 3, n -> n - 1)
                .mapToObj(n -> new EarlierListingsView.Entry(code(n), "P" + (100 + n), ListingState.URGENTLY_UNPUBLISHED,
                        null, List.of(new EarlierListingsView.Takedown(TakedownReasonGroup.COMPLAINT, NOTE,
                        open.get(n).takenDownAt(), null, false, false)), false))
                .toList();
        assertAll(
                () -> assertEquals(expected, view.otherUnits()),
                () -> assertTrue(view.hasMoreOtherUnits()),
                () -> assertEquals(List.of(), view.earlier()),
                () -> assertFalse(view.hasMoreEarlier()));
    }

    /**
     * E06S9-D12 (b): four full chunks of 250 listings with an open takedown, none of the same property: nothing kept,
     * hasMoreOtherUnits, no fifth chunk, and each chunk's units in one placement read of at most 250 ids.
     */
    @Test
    void earlierListings_fullFourthChunk_hasMoreOtherUnits() {
        String self = listing(1, UNIT, ListingState.UNPUBLISHED);
        units.place(UNIT, "P100", PROPERTY);
        for (int n = 2; n <= 1_001; n++) {
            units.place(unit(n), "Q" + n, OTHER_PROPERTY);
            takedown("T" + (10_000 + n), listing(n, unit(n), ListingState.URGENTLY_UNPUBLISHED), n, MANAGER, false);
        }

        EarlierListingsView view = service().earlierListings(self, REVIEWER_VIEWER);

        List<String> chunks = listings.calls().stream().filter(call -> call.startsWith("findOpenTakedownListings"))
                .toList();
        assertAll(
                () -> assertEquals(List.of(), view.otherUnits()),
                () -> assertTrue(view.hasMoreOtherUnits()),
                () -> assertEquals(List.of("findOpenTakedownListings null 250", "findOpenTakedownListings " + id(752)
                        + " 250", "findOpenTakedownListings " + id(502) + " 250", "findOpenTakedownListings " + id(252)
                        + " 250"), chunks),
                () -> assertEquals(List.of(1, 250, 250, 250, 250), units.calls.stream().map(List::size).toList()),
                () -> assertTrue(units.calls.stream().allMatch(call -> call.size() <= UnitInventoryPort.MAX_UNITS)));
    }

    /**
     * E06S9-D12 (b): a listing on another property's unit, one whose open takedown an approval handled and one on a unit
     * property does not know are left out; the same property's other unit is kept.
     */
    @Test
    void earlierListings_otherPropertyAndHandled_leftOut() {
        String self = listing(1, UNIT, ListingState.UNPUBLISHED);
        units.place(UNIT, "P100", PROPERTY);
        units.place(unit(2), "P102", PROPERTY);
        units.place(unit(3), "Q103", OTHER_PROPERTY);
        units.place(unit(4), "P104", PROPERTY);
        takedown("T2", listing(2, unit(2), ListingState.URGENTLY_UNPUBLISHED), 2, MANAGER, false);
        takedown("T3", listing(3, unit(3), ListingState.URGENTLY_UNPUBLISHED), 3, MANAGER, false);
        takedown("T4", listing(4, unit(4), ListingState.ARCHIVED), 4, MANAGER, false);
        listings.putHandling(new TakedownHandling("T4", id(9), 1, StopNote.of("Đã xác minh"), REVIEWER, ARCHIVED_AT));
        takedown("T5", listing(5, unit(5), ListingState.URGENTLY_UNPUBLISHED), 5, MANAGER, false);

        EarlierListingsView view = service().earlierListings(self, REVIEWER_VIEWER);

        assertAll(
                () -> assertEquals(List.of(code(2)), view.otherUnits().stream().map(EarlierListingsView.Entry::code)
                        .toList()),
                () -> assertFalse(view.hasMoreOtherUnits()));
    }

    /**
     * E06S9-D12: each earlier listing's state and archive by the archive read's rules: E05's ended agreement gives
     * AGREEMENT_ENDED and no time; no standing gives no group and no time; a stored record its group and time (before
     * E05's answer); a stored archive without a record nothing; an unarchived listing no archive.
     */
    @Test
    void earlierListings_archiveAnswers_byTheFiveRules() {
        listing(1, UNIT, ListingState.PUBLISHED);
        rights.standing(new AgreementStandingFacts(agreement(1), UNIT, "LONG_TERM_RENT", true, SALE));
        listingWithoutStanding(2, UNIT, ListingState.PAUSED);
        String recorded = listing(3, UNIT, ListingState.ARCHIVED);
        rights.standing(new AgreementStandingFacts(agreement(3), UNIT, "LONG_TERM_RENT", true, SALE));
        listings.putArchive(recorded, ArchiveRecord.byPerson(recorded, ArchiveReasonGroup.UNIT_LET, StopNote.of(NOTE),
                SALE, ARCHIVED_AT, ListingState.PUBLISHED));
        listing(4, UNIT, ListingState.ARCHIVED);
        listing(5, UNIT, ListingState.UNPUBLISHED);
        String self = listing(6, UNIT, ListingState.UNPUBLISHED);

        EarlierListingsView view = service().earlierListings(self, REVIEWER_VIEWER);

        assertAll(
                () -> assertEquals(List.of(code(5), code(4), code(3), code(2), code(1)),
                        view.earlier().stream().map(EarlierListingsView.Entry::code).toList()),
                () -> assertEquals(List.of(ListingState.UNPUBLISHED, ListingState.ARCHIVED, ListingState.ARCHIVED,
                        ListingState.ARCHIVED, ListingState.ARCHIVED),
                        view.earlier().stream().map(EarlierListingsView.Entry::state).toList()),
                () -> assertEquals(java.util.Arrays.asList(null,
                        new EarlierListingsView.Archive(null, null),
                        new EarlierListingsView.Archive(ArchiveReasonGroup.UNIT_LET, ARCHIVED_AT),
                        new EarlierListingsView.Archive(null, null),
                        new EarlierListingsView.Archive(ArchiveReasonGroup.AGREEMENT_ENDED, null)),
                        view.earlier().stream().map(EarlierListingsView.Entry::archiveOrNull).toList()));
    }

    /** E06S9-D12, D13: one standings read and one names read over both lists, distinct actors only. */
    @Test
    void earlierListings_oneStandingsReadOneNamesRead() {
        String earlier = listing(1, UNIT, ListingState.ARCHIVED);
        takedown("T1", earlier, 1, MANAGER, true);
        takedown("T2", earlier, 2, MANAGER, true);
        String self = listing(2, UNIT, ListingState.UNPUBLISHED);
        units.place(UNIT, "P100", PROPERTY);
        units.place(unit(3), "P103", PROPERTY);
        takedown("T3", listing(3, unit(3), ListingState.URGENTLY_UNPUBLISHED), 3, REVIEWER, false);
        names.put(MANAGER, NAME);

        EarlierListingsView view = service().earlierListings(self, REVIEWER_VIEWER);

        assertAll(
                () -> assertEquals(List.of("standings " + List.of(agreement(1), agreement(3))), rights.calls()),
                () -> assertEquals(1, nameCalls.size()),
                () -> assertEquals(Set.of(MANAGER, REVIEWER), Set.copyOf(nameCalls.getFirst())),
                () -> assertEquals(2, nameCalls.getFirst().size(), "distinct actors"),
                () -> assertEquals(1, listings.calls().stream().filter(call -> call.startsWith("findTakedowns")).count()),
                () -> assertEquals(NAME, view.earlier().getFirst().takedowns().getFirst().takenDownByNameOrNull()),
                () -> assertEquals(null, view.otherUnits().getFirst().takedowns().getFirst().takenDownByNameOrNull()));
    }

    /** brokerage-agreement E05-S12 spec S12-D10: each of the two reads asks E05 at its start. */
    @Test
    void rightsPort_oneRequest_oneInstant() {
        takedown("T1", listing(1, UNIT, ListingState.ARCHIVED), 1, MANAGER, false);
        String self = listing(2, UNIT, ListingState.UNPUBLISHED);
        units.place(UNIT, "P100", PROPERTY);

        assertAll(
                () -> OneInstant.assertOwn("marks", rights, () -> service().marks(self, SALE_VIEWER)),
                () -> OneInstant.assertOwn("earlierListings", rights,
                        () -> service().earlierListings(self, REVIEWER_VIEWER)));
    }

    /** E06S9-D2 (BR-7): a SALE, and a viewer without a role, are refused before any read. */
    @Test
    void earlierListings_withoutReviewRole_refusedNothingRead() {
        String self = listing(1, UNIT, ListingState.UNPUBLISHED);

        assertThrows(AccessDeniedException.class, () -> service().earlierListings(self, SALE_VIEWER));
        assertThrows(AccessDeniedException.class, () -> service().earlierListings("not-an-id",
                new ListingViewer("01CUSTOMER0000000000000001", Set.of("ROLE_CUSTOMER"))));

        assertAll(
                () -> assertEquals(List.of(), listings.calls()),
                () -> assertEquals(List.of(), rights.calls()),
                () -> assertEquals(List.of(), units.calls),
                () -> assertEquals(List.of(), nameCalls));
    }

    /** listing BR-2: the three views and their parts name no note and no name in their text. */
    @Test
    void views_toString_namesNoNoteOrName() {
        TakedownMarksView.Mark mark = new TakedownMarksView.Mark(code(1), TakedownReasonGroup.COMPLAINT, NOTE,
                ARCHIVED_AT, NAME);
        EarlierListingsView.Takedown takedown = new EarlierListingsView.Takedown(TakedownReasonGroup.COMPLAINT, NOTE,
                ARCHIVED_AT, NAME, true, false);
        EarlierListingsView.Archive archive = new EarlierListingsView.Archive(ArchiveReasonGroup.OTHER, ARCHIVED_AT);
        EarlierListingsView.Entry entry = new EarlierListingsView.Entry(code(1), "P101", ListingState.ARCHIVED, archive,
                List.of(takedown), false);
        List<Object> views = List.of(new TakedownMarksView(1, true, List.of(mark)), mark,
                new EarlierListingsView(List.of(entry), false, List.of(entry), false), entry, takedown, archive,
                new ListingArchiveView(id(1), true, ArchiveReasonGroup.OTHER, NOTE, ARCHIVED_AT, false,
                        ListingState.PAUSED, false));

        assertEquals(List.of(), views.stream().map(Object::toString)
                .filter(text -> text.contains(NOTE) || text.contains(NAME)).toList());
    }

    // ---- the world

    /** Listing n of the unit given, created n minutes after CREATED, in the state given; E05 answers its agreement. */
    private String listing(int n, String unitId, ListingState state) {
        String id = listingWithoutStanding(n, unitId, state);
        rights.standing(new AgreementStandingFacts(agreement(n), unitId, "LONG_TERM_RENT", false, SALE));
        return id;
    }

    /** As {@link #listing}, its agreement unknown to E05. */
    private String listingWithoutStanding(int n, String unitId, ListingState state) {
        Instant created = CREATED.plusSeconds(60L * n);
        listings.put(Listing.load(id(n), ListingCode.of(code(n)), unitId, TransactionType.LONG_TERM_RENT, agreement(n),
                state, SALE, created, created, 3L, List.of(ListingRevision.load("R" + n, 1, RevisionStatus.LIVE, SALE,
                        CREATED, CREATED, RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(),
                        RevisionFixtures.unitSnapshot(), CREATED, SALE, null, CREATED, null))));
        return id(n);
    }

    /** A takedown of the listing by the actor, at minute {@code minute} of the second hour; reinstated or open. */
    private TakedownRecord takedown(String takedownId, String listingId, int minute, String actor, boolean reinstated) {
        TakedownRecord open = TakedownRecord.opened(takedownId, listingId, TakedownReasonGroup.COMPLAINT,
                StopNote.of(NOTE), actor, CREATED.plusSeconds(3_600 + 60L * minute), ListingState.PUBLISHED);
        TakedownRecord record = reinstated
                ? open.reinstated(REVIEWER, open.takenDownAt().plusSeconds(30), StopNote.of("Đã xác minh"))
                : open;
        listings.putTakedown(record);
        return record;
    }

    private static String id(int n) {
        return String.format("01LISTING%017d", n);
    }

    private static String unit(int n) {
        return String.format("01UNIT%020d", n);
    }

    private static String agreement(int n) {
        return String.format("01AGREEMENT%015d", n);
    }

    private static String code(int n) {
        return "TD-2345-6" + ALPHABET.charAt(n / 32) + ALPHABET.charAt(n % 32) + "A";
    }

    /** Property's placements from a map; each call recorded; the other reads are not used here. */
    private static final class Placements implements UnitInventoryPort {

        private final Map<String, UnitPlacementFacts> known = new HashMap<>();
        private final List<List<String>> calls = new ArrayList<>();

        void place(String unitId, String unitCode, String propertyId) {
            known.put(unitId, new UnitPlacementFacts(unitId, unitCode, propertyId));
        }

        @Override
        public List<UnitPlacementFacts> placements(Collection<String> unitIds) {
            if (unitIds.size() > MAX_UNITS) {
                throw new IllegalArgumentException("at most " + MAX_UNITS + " units");
            }
            calls.add(List.copyOf(unitIds));
            return unitIds.stream().map(known::get).filter(Objects::nonNull).toList();
        }

        @Override
        public List<UnitAvailabilityFacts> availability(Collection<String> unitIds) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<UnitAddressFacts> address(String unitId) {
            throw new UnsupportedOperationException();
        }
    }
}
