package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.listing.core.application.exception.ListingCursorException;
import vn.sunvibe.listing.core.application.query.ListingListView;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitAgreementPair;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitDisplayFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.application.usecase.ListingListQuery;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.DisplayReason;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.StopNote;
import vn.sunvibe.listing.core.domain.model.listing.TakedownReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.TakedownRecord;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingListCriteria;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;
import vn.sunvibe.listing.core.testsupport.StubUnitInventoryPort;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.application.service.ListingListQueryServiceTest.query;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;

/**
 * The internal list's order, window and cursor (listing-publish E06-S16a spec E06S16a-D4, D5; ST-5) over the in-memory
 * fakes: newest id first, 50 rows and the 50th row's id; chunks of 251 read and 250 evaluated, at most four; the cursor
 * of each kind of caller when the window is full; a limited caller's cursor checked before any candidate; the criteria
 * of D5's table on every chunk; the scope applied before the set evaluation; a broken or failing port failing the read.
 */
class ListingListQueryServiceWindowTest {

    private static final Instant NOW = Instant.parse("2026-12-18T03:00:00Z");
    private static final String SALE = "01SALE00000000000000000001";
    private static final String OTHER_SALE = "01SALE00000000000000000002";
    private static final ListingViewer SALE_VIEWER = new ListingViewer(SALE, Set.of("ROLE_SALE"));
    private static final ListingViewer THIRD_SALE = new ListingViewer("01SALE00000000000000000003", Set.of("ROLE_SALE"));
    private static final ListingViewer MANAGER = new ListingViewer("01MANAGER00000000000000001",
            Set.of("ROLE_SALES_MANAGER"));
    private static final ListingListQuery NONE = query(null, null, null, null, null, null, null);
    /** Matches only the Unpublished listings of these fixtures; no SQL condition. */
    private static final ListingListQuery STATE_REASON = query(null, null, DisplayReason.LISTING_STATE, null, null,
            null, null);

    private final List<Integer> readSizes = new ArrayList<>();
    private InMemoryListingRepository listings = new InMemoryListingRepository();
    private StubAdvertisingRightPort rights = new StubAdvertisingRightPort() {
        @Override
        public UnitDisplayFacts displayFacts(Collection<UnitAgreementPair> pairs, Instant now) {
            readSizes.add(pairs.size());
            return super.displayFacts(pairs, now);
        }
    };
    private final StubUnitInventoryPort units = new StubUnitInventoryPort();

    private ListingListQueryService service() {
        return new ListingListQueryService(listings, rights.unitsFrom(units),
                new DisplayConditionsAssembler(rights, units, listings));
    }

    /** 60 matches: the 50 newest, the 50th row's id; that cursor's answer gives the other 10, no repeat, no gap. */
    @Test
    void listings_newestFirst_fiftyOfFiftyOneThenNoRepeatNoGap() {
        for (int number = 1; number <= 60; number++) {
            put(number, ListingState.UNPUBLISHED, SALE);
        }

        ListingListView first = service().listingsAt(NONE, MANAGER, NOW);
        ListingListView next = service().listingsAt(withCursor(NONE, first.nextCursorOrNull()), MANAGER, NOW);

        assertAll(
                () -> assertEquals(range(60, 11), idsOf(first)),
                () -> assertTrue(first.hasMore()),
                () -> assertEquals(idOf(11), first.nextCursorOrNull()),
                () -> assertEquals(range(10, 1), idsOf(next)),
                () -> assertFalse(next.hasMore()),
                () -> assertEquals(null, next.nextCursorOrNull()));
    }

    /** 600 candidates without a match: 251 asked each time, 250 evaluated, the next chunk below the 250th. */
    @Test
    void listings_chunks_251Asked250EvaluatedNextBelow250th() {
        for (int number = 1; number <= 600; number++) {
            put(number, ListingState.PUBLISHED, SALE);
        }

        ListingListView view = service().listingsAt(STATE_REASON, MANAGER, NOW);

        assertAll(
                () -> assertEquals(List.of(call(ListingListCriteria.NONE, null), call(ListingListCriteria.NONE,
                        idOf(351)), call(ListingListCriteria.NONE, idOf(101))), candidateCalls()),
                () -> assertEquals(List.of(250, 250, 100), readSizes),
                () -> assertEquals(new ListingListView(List.of(), false, null), view));
    }

    /**
     * 1,001 candidates, three matches: the window is full. A manager gets the 1,000th candidate's id, a SALE whose rows
     * these are the last row's id, a SALE with none of them no cursor.
     */
    @Test
    void listings_windowFull_cursorPerCaller() {
        candidates(1_001, 900, 500, 3);

        ListingListView manager = service().listingsAt(STATE_REASON, MANAGER, NOW);
        ListingListView sale = service().listingsAt(STATE_REASON, SALE_VIEWER, NOW);
        ListingListView third = service().listingsAt(STATE_REASON, THIRD_SALE, NOW);

        assertAll(
                () -> assertEquals(new ListingListView(manager.items(), true, idOf(2)), manager),
                () -> assertEquals(List.of(idOf(900), idOf(500), idOf(3)), idsOf(manager)),
                () -> assertEquals(new ListingListView(sale.items(), true, idOf(3)), sale),
                () -> assertEquals(List.of(idOf(900), idOf(500), idOf(3)), idsOf(sale)),
                () -> assertEquals(new ListingListView(List.of(), true, null), third));
    }

    /** Exactly 1,000 candidates, one match: the fourth chunk has no 251st, so nothing remains. */
    @Test
    void listings_exactlyThousand_noMore() {
        candidates(1_000, 3);

        ListingListView view = service().listingsAt(STATE_REASON, MANAGER, NOW);

        assertAll(
                () -> assertEquals(List.of(idOf(3)), idsOf(view)),
                () -> assertFalse(view.hasMore()),
                () -> assertEquals(null, view.nextCursorOrNull()),
                () -> assertEquals(4, candidateCalls().size()));
    }

    @Test
    void listings_shortChunk_endsNoMore() {
        for (int number = 1; number <= 30; number++) {
            put(number, number == 7 ? ListingState.UNPUBLISHED : ListingState.PUBLISHED, SALE);
        }

        ListingListView view = service().listingsAt(STATE_REASON, MANAGER, NOW);

        assertAll(
                () -> assertEquals(new ListingListView(view.items(), false, null), view),
                () -> assertEquals(List.of(idOf(7)), idsOf(view)),
                () -> assertEquals(List.of(call(ListingListCriteria.NONE, null)), candidateCalls()));
    }

    /** D4: a manager's cursor is a position, an unknown id too: the first chunk's bound, with no row read before it. */
    @Test
    void listings_managerCursor_boundWithoutLookup() {
        for (int number = 1; number <= 30; number++) {
            put(number, ListingState.UNPUBLISHED, OTHER_SALE);
        }
        String unknown = "01Z" + "%023d".formatted(1);

        ListingListView below = service().listingsAt(withCursor(NONE, idOf(20)), MANAGER, NOW);
        List<String> belowCalls = listings.calls();
        ListingListView fromUnknown = service().listingsAt(withCursor(NONE, unknown), MANAGER, NOW);

        assertAll(
                () -> assertEquals(call(ListingListCriteria.NONE, idOf(20)), belowCalls.getFirst()),
                () -> assertEquals(range(19, 1), idsOf(below)),
                () -> assertEquals(call(ListingListCriteria.NONE, unknown), listings.calls().get(belowCalls.size())),
                () -> assertEquals(range(30, 1), idsOf(fromUnknown)),
                () -> assertFalse(listings.calls().stream().anyMatch(call -> call.startsWith("findRow"))));
    }

    /**
     * D4: a SALE's cursor is read first, its row then one standings call with its agreement: their own listing is the
     * bound; an unknown id, another Sale's listing and a listing whose standing E05 does not return are refused before any
     * candidate is read.
     */
    @Test
    void listings_saleCursor_checkedBeforeAnyCandidate() {
        for (int number = 1; number <= 30; number++) {
            put(number, ListingState.UNPUBLISHED, number == 20 || number == 5 ? SALE : OTHER_SALE);
        }
        put(31, ListingState.UNPUBLISHED, SALE, false, null, CREATED);

        for (String refused : List.of("01Z" + "%023d".formatted(1), idOf(10), idOf(31))) {
            assertThrows(ListingCursorException.class,
                    () -> service().listingsAt(withCursor(NONE, refused), SALE_VIEWER, NOW), refused);
        }
        assertFalse(listings.calls().stream().anyMatch(call -> call.startsWith("findListCandidates")));
        int listingCallsBefore = listings.calls().size();
        int rightsCallsBefore = rights.calls().size();

        ListingListView own = service().listingsAt(withCursor(NONE, idOf(20)), SALE_VIEWER, NOW);

        assertAll(
                () -> assertEquals(List.of("findRow " + idOf(20), call(ListingListCriteria.NONE, idOf(20))),
                        listings.calls().subList(listingCallsBefore, listingCallsBefore + 2)),
                () -> assertEquals("standings [" + agreementOf(20) + "]", rights.calls().get(rightsCallsBefore)),
                () -> assertEquals(List.of(idOf(5)), idsOf(own)));
    }

    /** D5's table: each filter value's conditions reach the repository, the same on every chunk of one request. */
    @Test
    void listings_filters_criteriaAsTheTable() {
        LocalDate notFreshBound = LocalDate.of(2026, 12, 4);
        LocalDate dueBound = LocalDate.of(2026, 12, 8);
        Map<ListingListQuery, ListingListCriteria> table = new LinkedHashMap<>();
        table.put(query(ListingState.PAUSED, null, null, null, null, null, null),
                criteria(ListingState.PAUSED, false, false, false, null, null, null));
        table.put(query(ListingState.ARCHIVED, null, null, null, null, null, null), ListingListCriteria.NONE);
        table.put(query(null, true, null, null, null, null, null),
                criteria(ListingState.PUBLISHED, false, true, false, null, null, null));
        table.put(query(null, false, null, null, null, null, null), ListingListCriteria.NONE);
        table.put(STATE_REASON, ListingListCriteria.NONE);
        table.put(query(null, null, DisplayReason.ADVERTISING_RIGHT, null, null, null, null),
                criteria(null, true, false, false, null, null, null));
        table.put(query(null, null, DisplayReason.UNIT_NOT_AVAILABLE, null, null, null, null),
                criteria(null, true, false, false, null, null, null));
        table.put(query(null, null, DisplayReason.TERMS_NOT_IN_EFFECT, null, null, null, null),
                criteria(null, true, false, true, null, null, null));
        table.put(query(null, null, DisplayReason.FRESHNESS, null, null, null, null),
                criteria(null, true, false, false, notFreshBound, null, null));
        table.put(query(null, null, null, true, null, null, null), criteria(null, true, false, false, null, dueBound,
                null));
        table.put(query(null, null, null, false, null, null, null), ListingListCriteria.NONE);
        table.put(query(null, null, null, null, true, null, null), criteria(null, false, false, false, null, null,
                true));
        table.put(query(null, null, null, null, false, null, null), criteria(null, false, false, false, null, null,
                false));
        table.put(query(null, null, null, null, null, LocalDate.of(2027, 1, 1), null), ListingListCriteria.NONE);
        table.put(query(null, null, null, null, null, null, LocalDate.of(2027, 1, 1)), ListingListCriteria.NONE);
        table.put(query(ListingState.PAUSED, true, null, null, null, null, null),
                criteria(ListingState.PAUSED, false, true, false, null, null, null));

        table.forEach((query, expected) -> {
            listings = new InMemoryListingRepository();
            service().listingsAt(query, MANAGER, NOW);
            assertEquals(List.of(call(expected, null)), candidateCalls(), query.toString());
        });

        listings = new InMemoryListingRepository();
        for (int number = 1; number <= 300; number++) {
            put(number, ListingState.PUBLISHED, SALE);
        }
        ListingListCriteria unmarked = criteria(null, false, false, false, null, null, false);
        service().listingsAt(query(null, null, DisplayReason.LISTING_STATE, null, false, null, null), MANAGER, NOW);
        assertEquals(List.of(call(unmarked, null), call(unmarked, idOf(51))), candidateCalls());
    }

    /** D1: out-of-scope rows reach neither the set evaluation nor the marked-ids read; an Archived row in scope does. */
    @Test
    void listings_outOfScopeRows_neitherEvaluatedNorMarked() {
        put(4, ListingState.PUBLISHED, SALE);
        put(3, ListingState.PUBLISHED, OTHER_SALE);
        put(2, ListingState.ARCHIVED, SALE);
        put(1, ListingState.PUBLISHED, SALE, false, null, CREATED);

        ListingListView view = service().listingsAt(NONE, SALE_VIEWER, NOW);

        assertAll(
                () -> assertEquals(List.of(idOf(4), idOf(2)), idsOf(view)),
                () -> assertTrue(rights.calls().contains("displayFacts [" + unitOf(4) + " " + agreementOf(4) + ", "
                        + unitOf(2) + " " + agreementOf(2) + "]"), rights.calls().toString()),
                () -> assertEquals(1, rights.calls().stream().filter(call -> call.startsWith("displayFacts")).count()),
                () -> assertEquals(List.of(), units.calls(), "property is not asked a second time"),
                () -> assertTrue(listings.calls().contains("findMarkedListingIds [" + idOf(4) + ", " + idOf(2) + "]"),
                        listings.calls().toString()),
                () -> assertEquals(1, listings.calls().stream().filter(call -> call.startsWith("findMarkedListingIds"))
                        .count()));
    }

    /** A standings answer naming one agreement twice is a broken port: the read fails with nothing returned. */
    @Test
    void listings_standingAnsweredTwice_illegalState() {
        rights = new StubAdvertisingRightPort() {
            @Override
            public List<AgreementStandingFacts> standings(Collection<String> agreementIds, Instant now) {
                List<AgreementStandingFacts> answer = new ArrayList<>(super.standings(agreementIds, now));
                answer.add(answer.getFirst());
                return answer;
            }
        };
        for (int number = 1; number <= 3; number++) {
            put(number, ListingState.PUBLISHED, SALE);
        }

        assertThrows(IllegalStateException.class, () -> service().listingsAt(NONE, MANAGER, NOW));
    }

    /** A standings or display facts read that fails on the second chunk fails the read: no answer, no partial rows. */
    @Test
    void listings_portFailsSecondChunk_throwsNoRows() {
        RuntimeException down = new IllegalArgumentException("E05 is down");
        for (String failing : List.of("standings", "displayFacts")) {
            int[] reads = {0};
            rights = new StubAdvertisingRightPort() {
                @Override
                public List<AgreementStandingFacts> standings(Collection<String> agreementIds, Instant now) {
                    if (failing.equals("standings") && ++reads[0] == 2) {
                        throw down;
                    }
                    return super.standings(agreementIds, now);
                }

                @Override
                public UnitDisplayFacts displayFacts(Collection<UnitAgreementPair> pairs, Instant now) {
                    if (failing.equals("displayFacts") && ++reads[0] == 2) {
                        throw down;
                    }
                    return super.displayFacts(pairs, now);
                }
            };
            listings = new InMemoryListingRepository();
            for (int number = 1; number <= 300; number++) {
                put(number, ListingState.PUBLISHED, SALE);
            }

            assertSame(down, assertThrows(IllegalArgumentException.class,
                    () -> service().listingsAt(STATE_REASON, MANAGER, NOW)), failing);
            assertEquals(2, candidateCalls().size(), failing);
        }
    }

    /**
     * G-4's reach: a SALE whose one row lies below 1,001 candidates of others gets more but no row and no cursor; once
     * {@code takedownMarked=true} leaves fewer than 1,000 candidates before it, the row.
     */
    @Test
    void listings_saleRowBelowWindow_reachedThroughMarkFilter() {
        String unit = "01UMARKED00000000000000001";
        put(1, ListingState.URGENTLY_UNPUBLISHED, OTHER_SALE, true, unit, CREATED.minusSeconds(3_600));
        listings.putTakedown(TakedownRecord.opened("01TAKEDOWN0000000000000001", idOf(1), TakedownReasonGroup.COMPLAINT,
                StopNote.of("Khiếu nại"), MANAGER.userId(), CREATED.minusSeconds(1_800), ListingState.PUBLISHED));
        put(2, ListingState.UNPUBLISHED, SALE, true, unit, CREATED);
        for (int number = 3; number <= 1_003; number++) {
            put(number, ListingState.PUBLISHED, OTHER_SALE);
        }

        ListingListView unfiltered = service().listingsAt(NONE, SALE_VIEWER, NOW);
        ListingListView marked = service().listingsAt(query(null, null, null, null, true, null, null), SALE_VIEWER,
                NOW);

        assertAll(
                () -> assertEquals(new ListingListView(List.of(), true, null), unfiltered),
                () -> assertEquals(List.of(idOf(2)), idsOf(marked)),
                () -> assertFalse(marked.hasMore()));
    }

    @Test
    void listings_transaction_repeatableReadReadOnly() throws NoSuchMethodException {
        Transactional transactional = ListingListQueryService.class
                .getMethod("listings", ListingListQuery.class, ListingViewer.class)
                .getAnnotation(Transactional.class);

        assertAll(
                () -> assertTrue(transactional.readOnly()),
                () -> assertEquals(Isolation.REPEATABLE_READ, transactional.isolation()));
    }

    // ---- fixtures

    /** Listings 1 to {@code count}: Published and another Sale's, but Unpublished and the SALE's at the numbers given. */
    private void candidates(int count, int... saleNumbers) {
        Set<Integer> sale = new java.util.HashSet<>();
        for (int number : saleNumbers) {
            sale.add(number);
        }
        for (int number = 1; number <= count; number++) {
            put(number, sale.contains(number) ? ListingState.UNPUBLISHED : ListingState.PUBLISHED,
                    sale.contains(number) ? SALE : OTHER_SALE);
        }
    }

    private void put(int number, ListingState stored, String assignee) {
        put(number, stored, assignee, true, null, CREATED);
    }

    /**
     * A listing without a live revision or publication row, whose display facts hold: Unpublished it answers the
     * state's reason only, Published none. Its standing names the assignee, or E05 returns none.
     */
    private void put(int number, ListingState stored, String assignee, boolean standing, String unitOrNull,
                     Instant createdAt) {
        String unit = unitOrNull == null ? unitOf(number) : unitOrNull;
        String agreement = agreementOf(number);
        listings.put(Listing.load(idOf(number), ListingCode.of("TD-7K3M-Q9TX"), unit, TransactionType.LONG_TERM_RENT,
                agreement, stored, assignee, createdAt, createdAt, 7L,
                List.of(RevisionFixtures.withStatus(1, RevisionStatus.NEEDS_CHANGES))));
        listings.putFreshness(idOf(number), new FreshnessSummary(FreshnessPolicy.today(NOW).minusDays(3), true), null);
        if (standing) {
            rights.standing(new AgreementStandingFacts(agreement, unit, "LONG_TERM_RENT", false, assignee));
        }
        rights.review(new AdvertisingReviewFacts(unit, agreement, false, true, List.of(), LocalDate.of(2027, 3, 31),
                true, true, DisplayConditionsAssemblerTest.snapshotTerms(), null, null));
        units.availability(new UnitAvailabilityFacts(unit, "P" + number, "AVAILABLE", false));
    }

    private List<String> candidateCalls() {
        return listings.calls().stream().filter(call -> call.startsWith("findListCandidates")).toList();
    }

    private static String call(ListingListCriteria criteria, String before) {
        return "findListCandidates " + criteria + " " + before + " 251";
    }

    private static ListingListCriteria criteria(ListingState state, boolean notArchived, boolean withPublication,
                                                boolean withLive, LocalDate notFreshBound, LocalDate confirmedOnOrBefore,
                                                Boolean marked) {
        return new ListingListCriteria(state, notArchived, withPublication, withLive, notFreshBound,
                confirmedOnOrBefore, marked);
    }

    private static ListingListQuery withCursor(ListingListQuery query, String cursor) {
        return new ListingListQuery(query.stateOrNull(), query.visibleOrNull(), query.reasonOrNull(),
                query.reconfirmationDueOrNull(), query.takedownMarkedOrNull(), query.agreementEndFromOrNull(),
                query.agreementEndToOrNull(), cursor);
    }

    private static List<String> idsOf(ListingListView view) {
        return view.items().stream().map(ListingListView.Item::listingId).toList();
    }

    /** The ids from {@code high} down to {@code low}. */
    private static List<String> range(int high, int low) {
        List<String> ids = new ArrayList<>();
        for (int number = high; number >= low; number--) {
            ids.add(idOf(number));
        }
        return ids;
    }

    private static String idOf(int number) {
        return "01L" + "%023d".formatted(number);
    }

    private static String unitOf(int number) {
        return "01U" + "%023d".formatted(number);
    }

    private static String agreementOf(int number) {
        return "01A" + "%023d".formatted(number);
    }
}
