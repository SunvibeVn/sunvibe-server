package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.ListingListView;
import vn.sunvibe.listing.core.application.query.ListingPublicationView;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementTermsFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.application.shared.external.property.WardFacts;
import vn.sunvibe.listing.core.application.usecase.ListingListQuery;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.AgreementReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.DisplayReason;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingPublication;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.StopNote;
import vn.sunvibe.listing.core.domain.model.listing.TakedownReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.TakedownRecord;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingListCandidate;
import vn.sunvibe.listing.core.domain.repository.ListingListCriteria;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.OneInstant;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;
import vn.sunvibe.listing.core.testsupport.StubUnitInventoryPort;
import vn.sunvibe.listing.core.testsupport.StubVisitDatePort;
import vn.sunvibe.listing.core.testsupport.StubWardCatalogPort;
import vn.sunvibe.shared.time.AppClock;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;

/**
 * One row of the internal list and its filters (listing-publish E06-S16a spec E06S16a-D1 to D3, D5; ST-2 unit part,
 * ST-3, ST-4) over the in-memory fakes and the real display facts: each case's state, verdict, reasons, groups, flags
 * and end date; the parity with the public read and the publication read; the filters alone and together, the end-date
 * bounds, and the SQL conditions of each filter value holding for every row whose answer matches it.
 */
class ListingListQueryServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-18T03:00:00Z");
    private static final String SALE = "01SALE00000000000000000001";
    private static final String OTHER_SALE = "01SALE00000000000000000002";
    private static final ListingViewer SALE_VIEWER = new ListingViewer(SALE, Set.of("ROLE_SALE"));
    private static final ListingViewer MANAGER = new ListingViewer("01MANAGER00000000000000001",
            Set.of("ROLE_SALES_MANAGER"));
    private static final LocalDate END = LocalDate.of(2027, 3, 31);
    private static final LocalDate EARLY_END = LocalDate.of(2027, 1, 31);
    private static final ListingListQuery NONE = query(null, null, null, null, null, null, null);

    // the cases of ST-3, one listing each; the number orders their ids
    private static final int HOLDING = 1;
    private static final int OCCUPIED = 2;
    private static final int REFUSING = 3;
    private static final int PAUSED = 4;
    private static final int NO_LIVE = 5;
    private static final int ARCHIVED_STORED = 6;
    private static final int ARCHIVED_ENDED = 7;
    private static final int ARCHIVED_UNREADABLE = 8;
    private static final int PUBLISHED_UNREADABLE = 9;
    private static final int PAUSED_UNREADABLE = 10;
    private static final int LIVE_NO_ROW = 11;
    private static final int MARK_SOURCE = 12;
    private static final int MARKED = 13;
    private static final int TERMS_DIFFER = 14;
    private static final int CASES = 14;

    private final InMemoryListingRepository listings = new InMemoryListingRepository();
    private final StubUnitInventoryPort units = new StubUnitInventoryPort();
    private final StubAdvertisingRightPort rights = new StubAdvertisingRightPort().unitsFrom(units);
    private LocalDate today = FreshnessPolicy.today(NOW);

    private ListingListQueryService service() {
        return new ListingListQueryService(listings, rights, new DisplayConditionsAssembler(rights, units, listings));
    }

    @Test
    void listings_publishedHoldingEverything_shownNoReason() {
        everyCase();

        assertEquals(item(HOLDING, ListingState.PUBLISHED, true, true, List.of(), List.of(), false, false, END),
                itemOf(answer(NONE, MANAGER), HOLDING));
    }

    @Test
    void listings_unitOccupied_unitNotAvailable() {
        everyCase();

        assertEquals(item(OCCUPIED, ListingState.PUBLISHED, false, true, List.of(DisplayReason.UNIT_NOT_AVAILABLE),
                List.of(), false, false, END), itemOf(answer(NONE, MANAGER), OCCUPIED));
    }

    @Test
    void listings_e05Refusing_advertisingRightWithGroups() {
        everyCase();

        assertEquals(item(REFUSING, ListingState.PUBLISHED, false, true, List.of(DisplayReason.ADVERTISING_RIGHT),
                List.of(AgreementReasonGroup.SUSPENDED), false, false, END), itemOf(answer(NONE, MANAGER), REFUSING));
    }

    @Test
    void listings_paused_listingStateAndFailingReasons() {
        everyCase();

        assertEquals(item(PAUSED, ListingState.PAUSED, false, true, List.of(DisplayReason.LISTING_STATE,
                DisplayReason.FRESHNESS), List.of(), true, false, END), itemOf(answer(NONE, MANAGER), PAUSED));
    }

    /** D2 (3): no live revision, no terms to compare, so no TERMS_NOT_IN_EFFECT although E05 has terms in effect. */
    @Test
    void listings_unpublishedWithoutLiveRevision_noTermsReason() {
        everyCase();

        assertEquals(item(NO_LIVE, ListingState.UNPUBLISHED, false, true, List.of(DisplayReason.LISTING_STATE),
                List.of(), false, false, null), itemOf(answer(NONE, MANAGER), NO_LIVE));
    }

    /** D2 (1): stored Archived and an ended agreement; E05 refuses with a group, the freshness is due: neither shows. */
    @Test
    void listings_archivedStoredOrEnded_listingStateOnly() {
        everyCase();
        ListingListView view = answer(NONE, MANAGER);

        assertAll(
                () -> assertEquals(item(ARCHIVED_STORED, ListingState.ARCHIVED, false, true,
                        List.of(DisplayReason.LISTING_STATE), List.of(), false, false, EARLY_END),
                        itemOf(view, ARCHIVED_STORED)),
                () -> assertEquals(item(ARCHIVED_ENDED, ListingState.ARCHIVED, false, true,
                        List.of(DisplayReason.LISTING_STATE), List.of(), false, false, END),
                        itemOf(view, ARCHIVED_ENDED)));
    }

    /** D2 (1) wins over (2): an unknown E05 group changes nothing but leaves the end date as read. */
    @Test
    void listings_archivedUnreadable_sameAnswerEndDateKept() {
        everyCase();

        assertEquals(item(ARCHIVED_UNREADABLE, ListingState.ARCHIVED, false, true,
                List.of(DisplayReason.LISTING_STATE), List.of(), false, false, END),
                itemOf(answer(NONE, MANAGER), ARCHIVED_UNREADABLE));
    }

    @Test
    void listings_publishedUnreadable_notShownNoReason() {
        everyCase();

        assertEquals(item(PUBLISHED_UNREADABLE, ListingState.PUBLISHED, false, false, List.of(), List.of(), false,
                false, END), itemOf(answer(NONE, MANAGER), PUBLISHED_UNREADABLE));
    }

    @Test
    void listings_pausedUnreadable_listingStateOnly() {
        everyCase();

        assertEquals(item(PAUSED_UNREADABLE, ListingState.PAUSED, false, false, List.of(DisplayReason.LISTING_STATE),
                List.of(), false, false, END), itemOf(answer(NONE, MANAGER), PAUSED_UNREADABLE));
    }

    /** D2 (4): every condition holds but no publication row: not shown, no reason. */
    @Test
    void listings_liveWithoutPublicationRow_notShownNoReason() {
        everyCase();

        assertEquals(item(LIVE_NO_ROW, ListingState.PUBLISHED, false, true, List.of(), List.of(), false, false, END),
                itemOf(answer(NONE, MANAGER), LIVE_NO_ROW));
    }

    /**
     * ST-3 parity, at the clock of the two reads: {@code visible} is the public read's verdict for every readable row,
     * and {@code reasons} the publication read's live answer for every readable row not Archived with a live revision.
     */
    @Test
    void listings_readableRows_parityWithPublicAndPublicationReads() {
        Instant now = AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
        today = FreshnessPolicy.today(now);
        everyCase();
        ListingPublicQueryService publicReads = new ListingPublicQueryService(listings,
                new DisplayConditionsAssembler(rights, units, listings), new StubWardCatalogPort().ward(
                new WardFacts("20194", "Hải Vân", "WARD", "48", "Đà Nẵng")),
                new VisitDateAssembler(new StubVisitDatePort()), ShownPhotosAssemblerTest.noPhoto());
        ListingPublicationQueryService publicationReads = new ListingPublicationQueryService(listings,
                new InMemoryListingPhotoRepository(), rights, new DisplayConditionsAssembler(rights, units, listings));
        List<ListingListView.Item> readable = service().listingsAt(NONE, MANAGER, now).items().stream()
                .filter(ListingListView.Item::conditionsRead).toList();
        List<String> withLiveAnswer = new ArrayList<>();

        for (ListingListView.Item item : readable) {
            assertEquals(publiclyShown(publicReads, item.code()), item.visible(), "visible of " + item.listingId());
            if (item.state() == ListingState.ARCHIVED) {
                continue;
            }
            ListingPublicationView.Live live = publicationReads.publication(item.listingId(), MANAGER).liveOrNull();
            if (live != null) {
                withLiveAnswer.add(item.listingId());
                assertEquals(live.display().reasons(), item.reasons(), "reasons of " + item.listingId());
            }
        }
        assertAll(
                () -> assertEquals(CASES - 2, readable.size()),
                () -> assertEquals(Set.of(idOf(HOLDING), idOf(OCCUPIED), idOf(REFUSING), idOf(PAUSED), idOf(LIVE_NO_ROW),
                        idOf(TERMS_DIFFER)), Set.copyOf(withLiveAnswer)),
                () -> assertTrue(readable.stream().anyMatch(ListingListView.Item::visible)));
    }

    /** ST-2 unit part, E06S1-D5: a standing E05 no longer returns reads Archived for a manager; a SALE never sees it. */
    @Test
    void listings_standingMissing_archivedForManagerLeftOutForSale() {
        put(HOLDING, spec -> spec.standing = false);

        assertAll(
                () -> assertEquals(List.of(item(HOLDING, ListingState.ARCHIVED, false, true,
                        List.of(DisplayReason.LISTING_STATE), List.of(), false, false, END)),
                        answer(NONE, MANAGER).items()),
                () -> assertEquals(new ListingListView(List.of(), false, null), answer(NONE, SALE_VIEWER)));
    }

    @Test
    void listings_eachFilterAloneAndTwoTogether_and() {
        everyCase();

        assertAll(
                () -> assertEquals(ids(PAUSED_UNREADABLE, PAUSED), matches(query(ListingState.PAUSED, null, null, null,
                        null, null, null))),
                () -> assertEquals(ids(ARCHIVED_UNREADABLE, ARCHIVED_ENDED, ARCHIVED_STORED), matches(query(
                        ListingState.ARCHIVED, null, null, null, null, null, null))),
                () -> assertEquals(ids(HOLDING), matches(query(null, true, null, null, null, null, null))),
                () -> assertEquals(ids(TERMS_DIFFER, MARKED, MARK_SOURCE, LIVE_NO_ROW, PAUSED_UNREADABLE,
                        PUBLISHED_UNREADABLE, ARCHIVED_UNREADABLE, ARCHIVED_ENDED, ARCHIVED_STORED, NO_LIVE, PAUSED,
                        REFUSING, OCCUPIED), matches(query(null, false, null, null, null, null, null))),
                () -> assertEquals(ids(MARKED, MARK_SOURCE, PAUSED_UNREADABLE, ARCHIVED_UNREADABLE, ARCHIVED_ENDED,
                        ARCHIVED_STORED, NO_LIVE, PAUSED), matches(query(null, null, DisplayReason.LISTING_STATE, null,
                        null, null, null))),
                () -> assertEquals(ids(REFUSING), matches(query(null, null, DisplayReason.ADVERTISING_RIGHT, null, null,
                        null, null))),
                () -> assertEquals(ids(TERMS_DIFFER), matches(query(null, null, DisplayReason.TERMS_NOT_IN_EFFECT,
                        null, null, null, null))),
                () -> assertEquals(ids(OCCUPIED), matches(query(null, null, DisplayReason.UNIT_NOT_AVAILABLE, null,
                        null, null, null))),
                () -> assertEquals(ids(PAUSED), matches(query(null, null, DisplayReason.FRESHNESS, null, null, null,
                        null))),
                () -> assertEquals(ids(PAUSED), matches(query(null, null, null, true, null, null, null))),
                () -> assertEquals(ids(MARKED), matches(query(null, null, null, null, true, null, null))),
                () -> assertEquals(CASES - 1, matches(query(null, null, null, null, false, null, null)).size()),
                () -> assertEquals(ids(TERMS_DIFFER, LIVE_NO_ROW, PUBLISHED_UNREADABLE, REFUSING, OCCUPIED),
                        matches(query(ListingState.PUBLISHED, false, null, null, null, null, null))),
                () -> assertEquals(ids(MARKED), matches(query(null, null, DisplayReason.LISTING_STATE, null, true, null,
                        null))),
                () -> assertEquals(List.of(), matches(query(null, true, DisplayReason.LISTING_STATE, null, null, null,
                        null))));
    }

    /** ST-4: both bounds inclusive, each with its own input; no end date matches neither; from after to, nothing. */
    @Test
    void listings_endDateBounds_inclusiveNullNoMatchFromAfterTo() {
        everyCase();
        List<String> everyEnd = matches(NONE).stream().filter(id -> !id.equals(idOf(NO_LIVE))).toList();
        List<String> lateEnd = everyEnd.stream().filter(id -> !id.equals(idOf(ARCHIVED_STORED))).toList();

        assertAll(
                () -> assertEquals(lateEnd, matches(query(null, null, null, null, null, END, null))),
                () -> assertEquals(everyEnd, matches(query(null, null, null, null, null, EARLY_END, null))),
                () -> assertEquals(ids(ARCHIVED_STORED), matches(query(null, null, null, null, null, null, EARLY_END))),
                () -> assertEquals(everyEnd, matches(query(null, null, null, null, null, null, END))),
                () -> assertEquals(ids(ARCHIVED_STORED), matches(query(null, null, null, null, null, EARLY_END,
                        EARLY_END))),
                () -> assertEquals(List.of(), matches(query(null, null, null, null, null, END, EARLY_END))));
    }

    /** ST-4: no filter drops a row, and a filter selects rows without changing their answers. */
    @Test
    void listings_nullFilter_changesNoAnswer() {
        everyCase();
        List<ListingListView.Item> every = answer(NONE, MANAGER).items();
        ListingListQuery paused = query(ListingState.PAUSED, null, null, null, null, null, null);

        assertAll(
                () -> assertEquals(CASES, every.size()),
                () -> assertEquals(every.stream().filter(item -> item.state() == ListingState.PAUSED).toList(),
                        answer(paused, MANAGER).items()),
                () -> assertEquals(every, answer(new ListingListQuery(null, null, null, null, null, null, null, null),
                        MANAGER).items()));
    }

    /** D5: an unreadable row matches the state's reason only when not Published, no other reason, never shown. */
    @Test
    void listings_unreadableRow_matchesOnlyStateReason() {
        everyCase();
        Set<String> unreadable = Set.of(idOf(PUBLISHED_UNREADABLE), idOf(PAUSED_UNREADABLE));
        Predicate<String> isUnreadable = unreadable::contains;

        assertAll(
                () -> assertEquals(ids(PAUSED_UNREADABLE), matches(query(null, null, DisplayReason.LISTING_STATE, null,
                        null, null, null)).stream().filter(isUnreadable).toList()),
                () -> assertEquals(List.of(), List.of(DisplayReason.ADVERTISING_RIGHT, DisplayReason.TERMS_NOT_IN_EFFECT,
                        DisplayReason.UNIT_NOT_AVAILABLE, DisplayReason.FRESHNESS).stream()
                        .flatMap(reason -> matches(query(null, null, reason, null, null, null, null)).stream())
                        .filter(isUnreadable).toList()),
                () -> assertEquals(List.of(), matches(query(null, true, null, null, null, null, null)).stream()
                        .filter(isUnreadable).toList()));
    }

    /**
     * ST-4 implication: for each filter value of D5's table and each case whose answer matches it, the row's own data
     * meet the SQL conditions the service builds for that value, so no condition drops a matching row.
     */
    @Test
    void listings_everyFilterValue_sqlConditionHoldsForEveryMatch() {
        everyCase();
        List<ListingListView.Item> every = answer(NONE, MANAGER).items();
        Map<String, ListingListCandidate> data = new HashMap<>();
        listings.findListCandidates(ListingListCriteria.NONE, null, 1_000)
                .forEach(candidate -> data.put(candidate.row().listingId(), candidate));
        Set<String> marked = listings.findMarkedListingIds(data.keySet());
        Map<ListingListQuery, Predicate<ListingListView.Item>> values = new HashMap<>();
        for (ListingState state : ListingState.values()) {
            values.put(query(state, null, null, null, null, null, null), item -> item.state() == state);
        }
        for (DisplayReason reason : DisplayReason.values()) {
            values.put(query(null, null, reason, null, null, null, null), item -> item.reasons().contains(reason));
        }
        for (boolean value : List.of(true, false)) {
            values.put(query(null, value, null, null, null, null, null), item -> item.visible() == value);
            values.put(query(null, null, null, value, null, null, null), item -> item.reconfirmationDue() == value);
            values.put(query(null, null, null, null, value, null, null), item -> item.takedownMarked() == value);
        }
        values.put(query(null, null, null, null, null, EARLY_END, null), item -> item.agreementEndDateOrNull() != null
                && !item.agreementEndDateOrNull().isBefore(EARLY_END));
        values.put(query(null, null, null, null, null, null, END), item -> item.agreementEndDateOrNull() != null
                && !item.agreementEndDateOrNull().isAfter(END));
        List<String> checked = new ArrayList<>();

        values.forEach((query, matchesValue) -> {
            ListingListCriteria criteria = ListingListQueryService.criteriaOf(query, NOW);
            for (ListingListView.Item item : every.stream().filter(matchesValue).toList()) {
                checked.add(item.listingId());
                assertTrue(InMemoryListingRepository.meets(criteria, data.get(item.listingId()),
                        marked.contains(item.listingId())), query + " drops " + item.listingId());
            }
        });
        assertEquals(CASES, Set.copyOf(checked).size());
    }

    /** ST-4: the contradiction answers no row. */
    @Test
    void listings_pausedAndShown_noRow() {
        everyCase();

        assertEquals(new ListingListView(List.of(), false, null),
                answer(query(ListingState.PAUSED, true, null, null, null, null, null), MANAGER));
    }

    /**
     * brokerage-agreement E05-S12 spec S12-D10: the check of a SALE's cursor, the standings of the chunk and its display
     * facts are asked at one instant: the one given, or the start of the request.
     */
    @Test
    void rightsPort_oneRequest_oneInstant() {
        everyCase();
        ListingListQuery fromOccupied = new ListingListQuery(null, null, null, null, null, null, null, idOf(OCCUPIED));

        assertAll(
                () -> OneInstant.assertGiven("listingsAt", rights, NOW,
                        () -> assertEquals(1, service().listingsAt(fromOccupied, SALE_VIEWER, NOW).items().size())),
                () -> OneInstant.assertOwn("listings", rights, () -> service().listings(fromOccupied, SALE_VIEWER)));
        List<String> oneRequest = List.of("standings [01A" + "%023d".formatted(OCCUPIED) + "]",
                "standings [01A" + "%023d".formatted(HOLDING) + "]",
                "displayFacts [01U" + "%023d".formatted(HOLDING) + " 01A" + "%023d".formatted(HOLDING) + "]");
        assertEquals(List.of(oneRequest, oneRequest), List.of(rights.calls().subList(0, 3), rights.calls().subList(3, 6)));
    }

    // ---- fixtures

    /** The cases of ST-3, each on its own unit and agreement unless said, assigned to the SALE. */
    private void everyCase() {
        put(HOLDING, spec -> { });
        put(OCCUPIED, spec -> spec.availability = "OCCUPIED");
        put(REFUSING, spec -> {
            spec.allowed = false;
            spec.groups = List.of("SUSPENDED");
        });
        put(PAUSED, spec -> {
            spec.stored = ListingState.PAUSED;
            spec.publication = false;
            spec.freshness = new FreshnessSummary(today.minusDays(20), true);
        });
        put(NO_LIVE, spec -> {
            spec.stored = ListingState.UNPUBLISHED;
            spec.live = false;
            spec.endDate = null;
        });
        put(ARCHIVED_STORED, spec -> {
            spec.stored = ListingState.ARCHIVED;
            spec.live = false;
            spec.allowed = false;
            spec.groups = List.of("ENDED");
            spec.freshness = new FreshnessSummary(today.minusDays(12), true);
            spec.endDate = EARLY_END;
        });
        put(ARCHIVED_ENDED, spec -> {
            spec.ended = true;
            spec.allowed = false;
            spec.groups = List.of("ENDED");
        });
        put(ARCHIVED_UNREADABLE, spec -> {
            spec.stored = ListingState.ARCHIVED;
            spec.live = false;
            spec.allowed = false;
            spec.groups = List.of("NOT_A_GROUP");
        });
        put(PUBLISHED_UNREADABLE, spec -> {
            spec.allowed = false;
            spec.groups = List.of("NOT_A_GROUP");
        });
        put(PAUSED_UNREADABLE, spec -> {
            spec.stored = ListingState.PAUSED;
            spec.publication = false;
            spec.allowed = false;
            spec.groups = List.of("NOT_A_GROUP");
        });
        put(LIVE_NO_ROW, spec -> spec.publication = false);
        String markedUnit = "01UMARKED00000000000000001";
        put(MARK_SOURCE, spec -> {
            spec.stored = ListingState.URGENTLY_UNPUBLISHED;
            spec.live = false;
            spec.unit = markedUnit;
            spec.createdAt = CREATED.minusSeconds(3_600);
        });
        listings.putTakedown(TakedownRecord.opened("01TAKEDOWN0000000000000001", idOf(MARK_SOURCE),
                TakedownReasonGroup.COMPLAINT, StopNote.of("Khiếu nại"), MANAGER.userId(), CREATED.minusSeconds(1_800),
                ListingState.PUBLISHED));
        put(MARKED, spec -> {
            spec.stored = ListingState.UNPUBLISHED;
            spec.live = false;
            spec.unit = markedUnit;
        });
        put(TERMS_DIFFER, spec -> spec.inEffect = new AgreementTermsFacts.Terms(9_000_000L, "MONTHS", 2, null, 6, 1,
                DisplayConditionsAssemblerTest.snapshotTerms().fees()));
    }

    /** One listing and the facts of E05 and property for it: every condition holds unless the change says otherwise. */
    private void put(int number, Consumer<Spec> change) {
        Spec spec = new Spec(today);
        change.accept(spec);
        String id = idOf(number);
        String unit = spec.unit == null ? "01U" + "%023d".formatted(number) : spec.unit;
        String agreement = "01A" + "%023d".formatted(number);
        ListingRevision live = ListingRevision.load("R" + number, 1, RevisionStatus.LIVE, SALE, CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), RevisionFixtures.unitSnapshot(),
                CREATED, SALE, null, CREATED, null, true);
        Listing listing = Listing.load(id, ListingCode.draw(new Random(number)), unit, TransactionType.LONG_TERM_RENT,
                agreement, spec.stored, SALE, spec.createdAt, spec.createdAt, 7L,
                List.of(spec.live ? live : RevisionFixtures.withStatus(1, RevisionStatus.NEEDS_CHANGES)));
        listings.put(listing);
        if (spec.publication) {
            listings.putPublication(ListingPublication.of(listing, live).orElseThrow());
        }
        listings.putFreshness(id, spec.freshness, null);
        if (spec.standing) {
            rights.standing(new AgreementStandingFacts(agreement, unit, "LONG_TERM_RENT", spec.ended, SALE));
        }
        rights.review(new AdvertisingReviewFacts(unit, agreement, spec.ended, spec.allowed, spec.groups, spec.endDate,
                true, true, spec.inEffect, null, null));
        units.availability(new UnitAvailabilityFacts(unit, "P" + number, spec.availability, false));
    }

    /** What {@link #put} writes for one listing; the defaults hold every display condition. */
    private static final class Spec {
        ListingState stored = ListingState.PUBLISHED;
        boolean live = true;
        boolean publication = true;
        boolean standing = true;
        boolean ended;
        boolean allowed = true;
        List<String> groups = List.of();
        LocalDate endDate = END;
        AgreementTermsFacts.Terms inEffect = DisplayConditionsAssemblerTest.snapshotTerms();
        String availability = "AVAILABLE";
        FreshnessSummary freshness;
        String unit;
        Instant createdAt = CREATED;

        Spec(LocalDate today) {
            freshness = new FreshnessSummary(today.minusDays(3), true);
        }
    }

    private ListingListView answer(ListingListQuery query, ListingViewer viewer) {
        return service().listingsAt(query, viewer, NOW);
    }

    /** The ids a manager's answer to the query holds, in its order. */
    private List<String> matches(ListingListQuery query) {
        return answer(query, MANAGER).items().stream().map(ListingListView.Item::listingId).toList();
    }

    private static ListingListView.Item itemOf(ListingListView view, int number) {
        return view.items().stream().filter(item -> item.listingId().equals(idOf(number))).findFirst().orElseThrow();
    }

    /** The answer expected for a case: its id, code and creation time as {@link #put} writes them. */
    private ListingListView.Item item(int number, ListingState state, boolean visible, boolean conditionsRead,
                                      List<DisplayReason> reasons, List<AgreementReasonGroup> groups,
                                      boolean reconfirmationDue, boolean takedownMarked, LocalDate endDateOrNull) {
        return new ListingListView.Item(idOf(number), ListingCode.draw(new Random(number)).value(), state,
                number == MARK_SOURCE ? CREATED.minusSeconds(3_600) : CREATED, visible, conditionsRead, reasons, groups,
                reconfirmationDue, takedownMarked, endDateOrNull);
    }

    private static String idOf(int number) {
        return "01L" + "%023d".formatted(number);
    }

    private static List<String> ids(int... numbers) {
        List<String> ids = new ArrayList<>();
        for (int number : numbers) {
            ids.add(idOf(number));
        }
        return ids;
    }

    static ListingListQuery query(ListingState state, Boolean visible, DisplayReason reason, Boolean reconfirmationDue,
                                  Boolean takedownMarked, LocalDate agreementEndFrom, LocalDate agreementEndTo) {
        return new ListingListQuery(state, visible, reason, reconfirmationDue, takedownMarked, agreementEndFrom,
                agreementEndTo, null);
    }

    /** The public read's verdict: its answer, or its one "not found". */
    private static boolean publiclyShown(ListingPublicQueryService publicReads, String code) {
        try {
            publicReads.publicListing(code);
            return true;
        } catch (ListingNotFoundException hidden) {
            return false;
        }
    }
}
