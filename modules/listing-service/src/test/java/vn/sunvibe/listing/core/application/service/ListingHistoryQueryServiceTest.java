package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.ListingHistoryView;
import vn.sunvibe.listing.core.application.shared.external.account.StaffDirectoryPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryAction;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.OneInstant;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;

/**
 * A listing's history (listing-publish E06-S16a spec E06S16a-D6, D7, D8; ST-7 unit part) over the in-memory fakes: the
 * listing read's scope and its one "not found"; the page of 50 and its cursor; the actors' names asked once a page, the
 * actor of an urgent unpublish neither named to nor asked for a caller who does not read reviews; a row without an actor
 * read as the system's.
 */
class ListingHistoryQueryServiceTest {

    private static final String SALE = "01SALE00000000000000000001";
    private static final String OTHER_SALE = "01SALE00000000000000000002";
    private static final String MANAGER = "01MANAGER00000000000000001";
    private static final String REVIEWER = "01REVIEWER0000000000000001";
    private static final ListingViewer SALE_VIEWER = new ListingViewer(SALE, Set.of("ROLE_SALE"));
    private static final ListingViewer MANAGER_VIEWER = new ListingViewer(MANAGER, Set.of("ROLE_SALES_MANAGER"));
    private static final String LISTING = "01L00000000000000000000001";
    private static final String OTHERS_LISTING = "01L00000000000000000000002";

    private final InMemoryListingRepository listings = new InMemoryListingRepository();
    private final StubAdvertisingRightPort rights = new StubAdvertisingRightPort();
    private final Map<String, String> names = new HashMap<>(Map.of(SALE, "Nguyễn Văn An", MANAGER, "Trần Thị Bình",
            REVIEWER, "Lê Văn Cường"));
    private final List<Set<String>> nameCalls = new ArrayList<>();
    private final StaffDirectoryPort staff = userIds -> {
        nameCalls.add(Set.copyOf(userIds));
        assertEquals(Set.copyOf(userIds).size(), userIds.size(), "each id asked once");
        Map<String, String> found = new HashMap<>();
        userIds.stream().filter(names::containsKey).forEach(id -> found.put(id, names.get(id)));
        return found;
    };

    private ListingHistoryQueryService service() {
        return new ListingHistoryQueryService(listings, rights, staff);
    }

    /**
     * D7: a SALE gets no name on an urgent unpublish and the directory is not asked for an id acting only there; an id
     * that also acts in another row is asked, and named on that row only. A row with no actor is the system's.
     */
    @Test
    void history_limitedCaller_takedownOnlyActorNotAsked() {
        put(LISTING, SALE);
        everyKindOfRow();

        ListingHistoryView view = service().history(LISTING, null, SALE_VIEWER);

        assertAll(
                () -> assertEquals(List.of(Set.of(SALE, REVIEWER)), nameCalls),
                () -> assertEquals(List.of(
                        new ListingHistoryView.Item(ListingHistoryAction.LISTING_ARCHIVED, null, null, true, at(5)),
                        new ListingHistoryView.Item(ListingHistoryAction.LISTING_TAKEN_DOWN, null, null, false, at(4)),
                        new ListingHistoryView.Item(ListingHistoryAction.LISTING_TAKEN_DOWN, null, null, false, at(3)),
                        new ListingHistoryView.Item(ListingHistoryAction.REVISION_APPROVED, 1, "Lê Văn Cường", false,
                                at(2)),
                        new ListingHistoryView.Item(ListingHistoryAction.CREATED, null, "Nguyễn Văn An", false, at(1))),
                        view.items()),
                () -> assertFalse(view.hasMore()),
                () -> assertEquals(null, view.nextCursorOrNull()));
    }

    /** D7, one rule: the SALE who took their own listing down reads that row unnamed, and their other rows named. */
    @Test
    void history_saleWhoTookDown_ownRowUnnamed() {
        put(LISTING, SALE);
        listings.putHistory(LISTING,
                row(1, ListingHistoryAction.CREATED, null, SALE),
                row(2, ListingHistoryAction.LISTING_TAKEN_DOWN, null, SALE));

        ListingHistoryView view = service().history(LISTING, null, SALE_VIEWER);

        assertAll(
                () -> assertEquals(List.of(Set.of(SALE)), nameCalls),
                () -> assertEquals(List.of(
                        new ListingHistoryView.Item(ListingHistoryAction.LISTING_TAKEN_DOWN, null, null, false, at(2)),
                        new ListingHistoryView.Item(ListingHistoryAction.CREATED, null, "Nguyễn Văn An", false, at(1))),
                        view.items()));
    }

    /** D7: a reader of reviews gets every staff actor named, the urgent unpublish's too; an unknown account unnamed. */
    @Test
    void history_manager_everyStaffActorAsked() {
        put(LISTING, SALE);
        everyKindOfRow();
        names.remove(MANAGER);

        ListingHistoryView view = service().history(LISTING, null, MANAGER_VIEWER);

        assertAll(
                () -> assertEquals(List.of(Set.of(SALE, REVIEWER, MANAGER)), nameCalls),
                () -> assertEquals(List.of(
                        new ListingHistoryView.Item(ListingHistoryAction.LISTING_ARCHIVED, null, null, true, at(5)),
                        new ListingHistoryView.Item(ListingHistoryAction.LISTING_TAKEN_DOWN, null, "Lê Văn Cường",
                                false, at(4)),
                        new ListingHistoryView.Item(ListingHistoryAction.LISTING_TAKEN_DOWN, null, null, false, at(3)),
                        new ListingHistoryView.Item(ListingHistoryAction.REVISION_APPROVED, 1, "Lê Văn Cường", false,
                                at(2)),
                        new ListingHistoryView.Item(ListingHistoryAction.CREATED, null, "Nguyễn Văn An", false, at(1))),
                        view.items()));
    }

    /** D6: another Sale's listing, a malformed id, an unknown id and a listing without a standing: the one 404. */
    @Test
    void history_outOfScopeMalformedUnknown_notFound() {
        put(OTHERS_LISTING, OTHER_SALE);
        listings.putHistory(OTHERS_LISTING, row(1, ListingHistoryAction.CREATED, null, OTHER_SALE));
        String noStanding = "01L00000000000000000000003";
        listings.put(listing(noStanding));

        for (String refused : List.of(OTHERS_LISTING, "abc", "01L00000000000000000000009", noStanding)) {
            assertThrows(ListingNotFoundException.class, () -> service().history(refused, null, SALE_VIEWER), refused);
        }
        assertThrows(ListingNotFoundException.class, () -> service().history(null, null, MANAGER_VIEWER));
        assertAll(
                () -> assertFalse(listings.calls().stream().anyMatch(call -> call.startsWith("findHistory"))),
                () -> assertFalse(listings.calls().contains("findRow abc")),
                () -> assertEquals(List.of(), nameCalls));
    }

    /** D6: 50 rows, then the 50th row's id; that cursor's page holds the rest, newest first, no repeat. */
    @Test
    void history_fiftyOne_fiftyAndCursor() {
        put(LISTING, SALE);
        for (int number = 1; number <= 53; number++) {
            listings.putHistory(LISTING, row(number, ListingHistoryAction.REVISION_SAVED, 1, SALE));
        }

        ListingHistoryView first = service().history(LISTING, null, SALE_VIEWER);
        ListingHistoryView next = service().history(LISTING, first.nextCursorOrNull(), SALE_VIEWER);

        assertAll(
                () -> assertEquals(50, first.items().size()),
                () -> assertEquals(at(53), first.items().getFirst().occurredAt()),
                () -> assertTrue(first.hasMore()),
                () -> assertEquals(rowId(4), first.nextCursorOrNull()),
                () -> assertTrue(listings.calls().contains("findHistory " + LISTING + " null 51")),
                () -> assertTrue(listings.calls().contains("findHistory " + LISTING + " " + rowId(4) + " 51")),
                () -> assertEquals(List.of(at(3), at(2), at(1)),
                        next.items().stream().map(ListingHistoryView.Item::occurredAt).toList()),
                () -> assertFalse(next.hasMore()),
                () -> assertEquals(null, next.nextCursorOrNull()));
    }

    @Test
    void history_transaction_repeatableReadReadOnly() throws NoSuchMethodException {
        Transactional transactional = ListingHistoryQueryService.class
                .getMethod("history", String.class, String.class, ListingViewer.class)
                .getAnnotation(Transactional.class);

        assertAll(
                () -> assertTrue(transactional.readOnly()),
                () -> assertEquals(Isolation.REPEATABLE_READ, transactional.isolation()));
    }

    /** brokerage-agreement E05-S12 spec S12-D10: the history asks E05 at the start of the read. */
    @Test
    void rightsPort_oneRequest_oneInstant() {
        put(LISTING, SALE);
        everyKindOfRow();

        OneInstant.assertOwn("history", rights, () -> service().history(LISTING, null, SALE_VIEWER));
    }

    /** SV-375 (2), listing-publish US-10 AC-4: a staff name is private; a row of the history does not print it. */
    @Test
    void toString_row_noStaffName() {
        ListingHistoryView.Item item = new ListingHistoryView.Item(ListingHistoryAction.CREATED, 3, "Nguyễn Văn An",
                false, CREATED);

        assertAll(
                () -> assertFalse(new ListingHistoryView(List.of(item), false, null).toString().contains("Nguyễn")),
                () -> assertTrue(item.toString().contains("CREATED")));
    }

    // ---- fixtures

    /**
     * Five rows: created by the SALE, approved by the reviewer, taken down by the manager (that id acts nowhere else),
     * taken down by the reviewer, archived by the system.
     */
    private void everyKindOfRow() {
        listings.putHistory(LISTING,
                row(1, ListingHistoryAction.CREATED, null, SALE),
                row(2, ListingHistoryAction.REVISION_APPROVED, 1, REVIEWER),
                row(3, ListingHistoryAction.LISTING_TAKEN_DOWN, null, MANAGER),
                row(4, ListingHistoryAction.LISTING_TAKEN_DOWN, null, REVIEWER),
                row(5, ListingHistoryAction.LISTING_ARCHIVED, null, null));
    }

    private void put(String listingId, String assignee) {
        Listing listing = listing(listingId);
        listings.put(listing);
        rights.standing(new AgreementStandingFacts(listing.agreementId(), listing.unitId(), "LONG_TERM_RENT", false,
                assignee));
    }

    private static Listing listing(String listingId) {
        String suffix = listingId.substring(3);
        return Listing.load(listingId, ListingCode.of("TD-7K3M-Q9TX"), "01U" + suffix, TransactionType.LONG_TERM_RENT,
                "01A" + suffix, ListingState.UNPUBLISHED, SALE, CREATED, CREATED, 7L,
                List.of(RevisionFixtures.withStatus(1, RevisionStatus.NEEDS_CHANGES)));
    }

    private static ListingHistoryEntry row(int number, ListingHistoryAction action, Integer revisionNo,
                                           String actorOrNull) {
        return new ListingHistoryEntry(rowId(number), action, revisionNo, actorOrNull, at(number));
    }

    private static String rowId(int number) {
        return "01H" + "%023d".formatted(number);
    }

    private static Instant at(int number) {
        return CREATED.plusSeconds(60L * number);
    }
}
