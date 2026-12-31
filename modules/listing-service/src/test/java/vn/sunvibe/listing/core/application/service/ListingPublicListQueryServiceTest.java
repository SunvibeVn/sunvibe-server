package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.query.ListingPublicCardView;
import vn.sunvibe.listing.core.application.query.ListingPublicListView;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementTermsFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.application.shared.external.property.WardFacts;
import vn.sunvibe.listing.core.application.usecase.ListingPublicListQuery;
import vn.sunvibe.listing.core.domain.model.listing.ChargeUnit;
import vn.sunvibe.listing.core.domain.model.listing.DepositBasis;
import vn.sunvibe.listing.core.domain.model.listing.FeeBasis;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingPublication;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.ListingUrlWords;
import vn.sunvibe.listing.core.domain.model.listing.Pets;
import vn.sunvibe.listing.core.domain.model.listing.PublicListOrder;
import vn.sunvibe.listing.core.domain.model.listing.RevisionContent;
import vn.sunvibe.listing.core.domain.model.listing.RevisionFeatures;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.RevisionTerms;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.domain.model.listing.UnitSnapshot;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;
import vn.sunvibe.listing.core.testsupport.StubUnitInventoryPort;
import vn.sunvibe.listing.core.testsupport.StubVisitDatePort;
import vn.sunvibe.listing.core.testsupport.StubWardCatalogPort;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.NOW;

/**
 * The public list of shown listings (listing-search E07-S13 spec E07S13-D7 to D10; criteria AC-1 to AC-5, AC-9, AC-10
 * unit part): the candidates of the SQL prefilter read in chunks, each chunk's display facts read in one set read and the
 * rule of a shown listing applied to each, newest confirmation first; 20 cards a page, at most 50 pages; the count stops
 * at 1,000 and so does the walk, at the 1,001st shown listing; an entry listing cannot read or a ward the catalog cannot
 * place fails the whole read; the page's publications and wards are read once each. The fakes are those of
 * {@code ListingPublicQueryServiceTest}; every listing here has its own unit and agreement, E05 allowing with the
 * snapshot's terms, the unit available and a valid confirmation of the day given.
 */
class ListingPublicListQueryServiceTest {

    private static final WardFacts HAI_VAN = new WardFacts("20194", "Hải Vân", "WARD", "48", "Đà Nẵng");
    private static final WardFacts HAI_CHAU = new WardFacts("20195", "Hải Châu", "WARD", "48", "Đà Nẵng");
    private static final WardFacts HOA_VANG = new WardFacts("20196", "Hòa Vang", "COMMUNE", "48", "Đà Nẵng");

    private final InMemoryListingRepository listings = new InMemoryListingRepository();
    private final StubUnitInventoryPort units = new StubUnitInventoryPort();
    private final StubAdvertisingRightPort rights = new StubAdvertisingRightPort().unitsFrom(units);
    private final StubWardCatalogPort wards = new StubWardCatalogPort().ward(HAI_VAN).ward(HAI_CHAU).ward(HOA_VANG);
    private final LocalDate today = FreshnessPolicy.today(Instant.now());
    private int stored;

    private ListingPublicQueryService service() {
        return new ListingPublicQueryService(listings, new DisplayConditionsAssembler(rights, units, listings), wards,
                new VisitDateAssembler(new StubVisitDatePort()), ShownPhotosAssemblerTest.noPhoto());
    }

    /**
     * E07S13-D8: a later confirmation first, then the later put live, then the code; E07S13-D6: each card carries the
     * code, the URL words, the type, the catalog's names and kind, rooms, area, the published terms, the title and the
     * confirmation date.
     */
    @Test
    void publicListings_newestConfirmationFirst_orderAndFields() {
        String oneDayEarly = shown(today.minusDays(1), NOW);
        String threeDays = shown(today.minusDays(3), NOW.plusSeconds(600));
        String oneDayLate = shown(today.minusDays(1), NOW.plusSeconds(60));
        String twoDays = shown(today.minusDays(2), NOW);
        String oneDayTie = shown(today.minusDays(1), NOW);

        ListingPublicListView view = service().publicListings(ListingPublicListQuery.unfiltered(1));

        ListingPublication publication = listings.findPublication(oneDayLate).orElseThrow();
        ListingPublicCardView card = view.cards().getFirst();
        assertAll(
                () -> assertEquals(List.of(oneDayLate, oneDayEarly, oneDayTie, twoDays, threeDays), codes(view)),
                () -> assertEquals(List.of(5, 0), List.of(view.count(), view.countCapped() ? 1 : 0)),
                () -> assertFalse(view.hasNext()),
                () -> assertEquals(List.of(oneDayLate, ListingUrlWords.of("APARTMENT", 2, "WARD", "Hải Vân").value(),
                        "APARTMENT", "Đà Nẵng", "Hải Vân", "WARD"), List.of(card.code(), card.urlWords(),
                        card.propertyTypeOrNull(), card.provinceNameOrNull(), card.wardNameOrNull(),
                        card.wardTypeOrNull())),
                () -> assertEquals(List.of(2, 1), List.of(card.bedrooms(), card.bathrooms())),
                () -> assertEquals(32.5, card.areaSqm()),
                () -> assertEquals(publication.terms(), card.terms()),
                () -> assertEquals(RevisionFixtures.TITLE, card.title()),
                () -> assertEquals(today.minusDays(1), card.lastConfirmedOn()));
    }

    /** E07S13-D7: a candidate a display condition hides (E05 not allowed, the unit occupied) is skipped and not counted. */
    @Test
    void publicListings_hiddenCandidatesSkipped_countOnlyVisible() {
        String first = shown(today.minusDays(1), NOW);
        String suspended = shown(today.minusDays(2), NOW);
        rights.review(review(unitOf(suspended), agreementOf(suspended), false, List.of("SUSPENDED")));
        String occupied = shown(today.minusDays(3), NOW);
        units.availability(new UnitAvailabilityFacts(unitOf(occupied), "P101", "OCCUPIED", false));
        String last = shown(today.minusDays(4), NOW);

        ListingPublicListView view = service().publicListings(ListingPublicListQuery.unfiltered(1));

        assertAll(
                () -> assertEquals(List.of(first, last), codes(view)),
                () -> assertEquals(2, view.count()),
                () -> assertFalse(view.countCapped()));
    }

    /** E07S13-D8: 260 shown listings take two chunks of 250; page 13 holds the 241st to the 260th. */
    @Test
    void publicListings_chunkBoundary_walksPastTwoHundredFifty() {
        List<String> inOrder = shownInOrder(260);

        ListingPublicListView view = service().publicListings(ListingPublicListQuery.unfiltered(13));

        assertAll(
                () -> assertEquals(260, view.count()),
                () -> assertFalse(view.countCapped()),
                () -> assertEquals(inOrder.subList(240, 260), codes(view)),
                () -> assertFalse(view.hasNext()),
                () -> assertEquals(2, listings.publicListCandidateReads()));
    }

    /** E07S13-D7: exactly 1,000 shown listings are counted in full; page 50 is their last 20. */
    @Test
    void publicListings_thousandVisible_notCapped() {
        List<String> inOrder = shownInOrder(1_000);

        ListingPublicListView view = service().publicListings(ListingPublicListQuery.unfiltered(50));

        assertAll(
                () -> assertEquals(1_000, view.count()),
                () -> assertFalse(view.countCapped()),
                () -> assertEquals(inOrder.subList(980, 1_000), codes(view)),
                () -> assertFalse(view.hasNext()));
    }

    /**
     * E07S13-D7, D8: with 1,300 shown listings the count stops at 1,000 and is capped; the walk stops at the 1,001st, in
     * the fifth chunk; page 50 is the last page, page 49 has a next one.
     */
    @Test
    void publicListings_thousandOneVisible_cappedAndWalkStops() {
        List<String> inOrder = shownInOrder(1_300);

        ListingPublicListView last = service().publicListings(ListingPublicListQuery.unfiltered(50));
        int reads = listings.publicListCandidateReads();
        ListingPublicListView beforeLast = service().publicListings(ListingPublicListQuery.unfiltered(49));

        assertAll(
                () -> assertEquals(1_000, last.count()),
                () -> assertTrue(last.countCapped()),
                () -> assertEquals(inOrder.subList(980, 1_000), codes(last)),
                () -> assertFalse(last.hasNext()),
                () -> assertEquals(5, reads),
                () -> assertTrue(beforeLast.hasNext()),
                () -> assertEquals(inOrder.subList(960, 980), codes(beforeLast)));
    }

    /** E07S13-D7: a page after the last shown listing has no card and keeps the count. */
    @Test
    void publicListings_pastTheEnd_noCardsCountKept() {
        shownInOrder(25);

        ListingPublicListView view = service().publicListings(ListingPublicListQuery.unfiltered(3));

        assertAll(
                () -> assertEquals(List.of(), view.cards()),
                () -> assertEquals(25, view.count()),
                () -> assertFalse(view.hasNext()));
    }

    @Test
    void publicListings_noVisible_emptyCountZero() {
        ListingPublicListView view = service().publicListings(ListingPublicListQuery.unfiltered(1));

        assertAll(
                () -> assertEquals(List.of(), view.cards()),
                () -> assertEquals(0, view.count()),
                () -> assertFalse(view.countCapped()),
                () -> assertFalse(view.hasNext()));
    }

    /**
     * E07S13-D9: an entry of a chunk listing cannot read (an E05 group it does not know) fails the read, even when it
     * comes after the page asked for: no view.
     */
    @Test
    void publicListings_unreadableEntry_failsTheRead() {
        List<String> inOrder = shownInOrder(30);
        String lastOne = inOrder.getLast();
        rights.review(review(unitOf(lastOne), agreementOf(lastOne), false, List.of("SOMETHING_NEW")));

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> service().publicListings(ListingPublicListQuery.unfiltered(1)));

        assertFalse(failure.getMessage().contains(lastOne));
    }

    /** E07S13-D9, E07S1-D2: a card's ward the catalog does not hold, or holds in another province, fails the read. */
    @Test
    void publicListings_wardUnknownOrOtherProvince_failsTheRead() {
        shown(today.minusDays(1), NOW);
        ListingPublicQueryService emptyCatalog = new ListingPublicQueryService(listings,
                new DisplayConditionsAssembler(rights, units, listings), new StubWardCatalogPort(),
                new VisitDateAssembler(new StubVisitDatePort()), ShownPhotosAssemblerTest.noPhoto());

        assertThrows(IllegalStateException.class,
                () -> emptyCatalog.publicListings(ListingPublicListQuery.unfiltered(1)));

        wards.ward(new WardFacts("20194", "Hải Vân", "WARD", "79", "Hồ Chí Minh"));
        assertThrows(IllegalStateException.class,
                () -> service().publicListings(ListingPublicListQuery.unfiltered(1)));
    }

    /** E07S13-D10: 20 cards over three wards read the catalog once per ward. */
    @Test
    void publicListings_wardReadOncePerDistinctWard() {
        for (int index = 0; index < 20; index++) {
            WardFacts ward = List.of(HAI_VAN, HAI_CHAU, HOA_VANG).get(index % 3);
            shown(today.minusDays(1), NOW.minusSeconds(index), new UnitSnapshot("APARTMENT", "48", "Đà Nẵng",
                    ward.wardCode(), ward.wardName(), 2, 1, 32.5));
        }

        ListingPublicListView view = service().publicListings(ListingPublicListQuery.unfiltered(1));

        assertAll(
                () -> assertEquals(20, view.cards().size()),
                () -> assertEquals(List.of("ward 20194", "ward 20195", "ward 20196"), wards.calls()));
    }

    /**
     * listing-detail E07-S3 spec E07S3-D8: the list's cards carry no visit date, so the list never reads survey, though
     * every shown listing's unit has usable sources, so a read would carry ids.
     */
    @Test
    void publicList_neverReadsVisitDates() {
        List<String> inOrder = shownInOrder(3);
        for (String code : inOrder) {
            units.availability(new UnitAvailabilityFacts(unitOf(code), "P101", "AVAILABLE", false,
                    List.of("01REV-" + code)));
        }
        StubVisitDatePort visitDates = new StubVisitDatePort();
        ListingPublicQueryService service = new ListingPublicQueryService(listings,
                new DisplayConditionsAssembler(rights, units, listings), wards, new VisitDateAssembler(visitDates),
                ShownPhotosAssemblerTest.noPhoto());

        ListingPublicListView view = service.publicListings(ListingPublicListQuery.unfiltered(1));

        assertAll(
                () -> assertEquals(inOrder, codes(view)),
                () -> assertEquals(List.of(), visitDates.calls()));
    }

    /** E07S13-D5: the use case takes pages 1 to 50 only; the edge answers 400 before it is called. */
    @Test
    void publicListings_pageOutsideOneToFifty_refused() {
        assertThrows(IllegalArgumentException.class,
                () -> service().publicListings(ListingPublicListQuery.unfiltered(0)));
        assertThrows(IllegalArgumentException.class,
                () -> service().publicListings(ListingPublicListQuery.unfiltered(51)));
    }

    // ==================== listing-search E07-S8: place filters and the three orders (spec 5.2) ====================

    /**
     * listing-search E07-S8 spec 5.2 (E07S8-D8, D9; listing-search BR-3): only the listings published in the province
     * and in one of the wards asked are shown, and the count counts only them.
     */
    @Test
    void publicListings_provinceAndWards_onlyThosePlaces() {
        WardFacts phucXa = new WardFacts("00004", "Phúc Xá", "WARD", "01", "Hà Nội");
        wards.ward(phucXa);
        String haiVan = shown(today.minusDays(1), NOW, snapshotIn(HAI_VAN));
        String haiChau = shown(today.minusDays(2), NOW, snapshotIn(HAI_CHAU));
        shown(today.minusDays(3), NOW, snapshotIn(HOA_VANG));
        shown(today.minusDays(4), NOW, snapshotIn(phucXa));

        ListingPublicListView view = service().publicListings(new ListingPublicListQuery(1, "48",
                List.of("20194", "20195"), null, null, PublicListOrder.LATEST_CONFIRMED));

        assertAll(
                () -> assertEquals(List.of(haiVan, haiChau), codes(view)),
                () -> assertEquals(2, view.count()),
                () -> assertFalse(view.countCapped()),
                () -> assertFalse(view.hasNext()));
    }

    /**
     * E07S8-D9 (listing-search BR-4, orders 2 and 3): the monthly rent ascending or descending first, then among equal
     * rents the latest confirmation, the latest put live, the code; every listing is in both answers.
     */
    @Test
    void publicListings_rentOrders_rentThenDefault() {
        UnitSnapshot haiVan = snapshotIn(HAI_VAN);
        String low = shown(today.minusDays(2), NOW, haiVan, 6_000_000L);
        String high = shown(today.minusDays(3), NOW, haiVan, 7_000_000L);
        String tieOldest = shown(today.minusDays(4), NOW.plusSeconds(60), haiVan, 6_500_000L);
        String tieEarlyLive = shown(today.minusDays(1), NOW, haiVan, 6_500_000L);
        String tieLateLive = shown(today.minusDays(1), NOW.plusSeconds(60), haiVan, 6_500_000L);

        ListingPublicListView ascending = service().publicListings(new ListingPublicListQuery(1, null, List.of(),
                null, null, PublicListOrder.RENT_ASC));
        ListingPublicListView descending = service().publicListings(new ListingPublicListQuery(1, null, List.of(),
                null, null, PublicListOrder.RENT_DESC));

        assertAll(
                () -> assertEquals(List.of(low, tieLateLive, tieEarlyLive, tieOldest, high), codes(ascending)),
                () -> assertEquals(List.of(6_000_000L, 6_500_000L, 6_500_000L, 6_500_000L, 7_000_000L),
                        rents(ascending)),
                () -> assertEquals(List.of(high, tieLateLive, tieEarlyLive, tieOldest, low), codes(descending)),
                () -> assertEquals(List.of(7_000_000L, 6_500_000L, 6_500_000L, 6_500_000L, 6_000_000L),
                        rents(descending)),
                () -> assertEquals(List.of(5, 5), List.of(ascending.count(), descending.count())));
    }

    /**
     * E07S8-D8 (E07S13-D7): the count of a filtered list stops at 1,000 and is capped as the unfiltered one; a province
     * with five shown listings counts five, not capped.
     */
    @Test
    void publicListings_filteredCount_cappedAtThousand() {
        WardFacts phucXa = new WardFacts("00004", "Phúc Xá", "WARD", "01", "Hà Nội");
        wards.ward(phucXa);
        shownInOrder(1_001);
        List<String> inHanoi = new ArrayList<>();
        for (int index = 0; index < 5; index++) {
            inHanoi.add(shown(today.minusDays(2), NOW.minusSeconds(index), snapshotIn(phucXa)));
        }

        ListingPublicListView daNang = service().publicListings(new ListingPublicListQuery(1, "48", List.of(),
                null, null, PublicListOrder.LATEST_CONFIRMED));
        ListingPublicListView hanoi = service().publicListings(new ListingPublicListQuery(1, "01", List.of(),
                null, null, PublicListOrder.LATEST_CONFIRMED));

        assertAll(
                () -> assertEquals(1_000, daNang.count()),
                () -> assertTrue(daNang.countCapped()),
                () -> assertEquals(5, hanoi.count()),
                () -> assertFalse(hanoi.countCapped()),
                () -> assertEquals(inHanoi, codes(hanoi)));
    }

    // ==================== listing-search E07-S9: the rent filter (spec 5.1) ====================

    /**
     * listing-search E07-S9 spec 4.1 (E07S9-D1; listing-search US-3 AC-4, BR-3, E-7): the filter reads the published
     * monthly rent alone, both ends included: the fee of 3,000,000 and the deposit of a listing at 5,000,000 do not put it
     * above "to 5,000,000", and a listing that records no rooms and no area (0 of each) stays in.
     */
    @Test
    void publicListings_rentRange_rentAlone() {
        UnitSnapshot haiVan = snapshotIn(HAI_VAN);
        String withFeeAndDeposit = shown(today.minusDays(1), NOW, haiVan, 5_000_000L, 3_000_000L);
        String withoutRoomsOrArea = shown(today.minusDays(2), NOW, new UnitSnapshot(haiVan.assetTypeOrNull(),
                haiVan.provinceCodeOrNull(), haiVan.provinceNameOrNull(), haiVan.wardCodeOrNull(),
                haiVan.wardNameOrNull(), 0, 0, 0), 4_500_000L);
        String above = shown(today.minusDays(3), NOW, haiVan, 5_000_001L);

        ListingPublicListView upTo = service().publicListings(rentsOf(null, 5_000_000L));
        ListingPublicListView from = service().publicListings(rentsOf(5_000_000L, null));
        ListingPublicListView inverted = service().publicListings(rentsOf(5_000_001L, 5_000_000L));

        assertAll(
                () -> assertEquals(List.of(withFeeAndDeposit, withoutRoomsOrArea), codes(upTo)),
                () -> assertEquals(2, upTo.count()),
                () -> assertEquals(List.of(3_000_000L, DepositBasis.MONTHS), List.of(
                        upTo.cards().getFirst().terms().fees().getLast().amountOrNull(),
                        upTo.cards().getFirst().terms().deposit().basis())),
                () -> assertEquals(List.of(withFeeAndDeposit, above), codes(from)),
                () -> assertEquals(List.of(), codes(inverted)),
                () -> assertEquals(0, inverted.count()));
    }

    /**
     * Spec 4.1 (listing-search US-3 AC-5, BR-3): the place and the rent combine with AND, the wards among themselves with
     * OR; the count, its cap and the pages are those of the listings that match both.
     */
    @Test
    void publicListings_placeAndRent_countOfBoth() {
        List<String> matching = new ArrayList<>();
        for (int index = 0; index < 1_001; index++) {
            matching.add(shown(today.minusDays(1), NOW.minusSeconds(index),
                    snapshotIn(index % 2 == 0 ? HAI_VAN : HAI_CHAU), 6_000_000L));
        }
        shown(today.minusDays(1), NOW.plusSeconds(1), snapshotIn(HAI_VAN), 9_000_000L);
        shown(today.minusDays(1), NOW.plusSeconds(1), snapshotIn(HOA_VANG), 6_000_000L);

        ListingPublicListView both = service().publicListings(new ListingPublicListQuery(50, "48",
                List.of("20194", "20195"), 5_000_000L, 7_000_000L, PublicListOrder.LATEST_CONFIRMED));
        ListingPublicListView dear = service().publicListings(new ListingPublicListQuery(1, "48",
                List.of("20194", "20195"), 8_000_000L, null, PublicListOrder.LATEST_CONFIRMED));
        ListingPublicListView otherWard = service().publicListings(new ListingPublicListQuery(1, "48",
                List.of("20196"), 5_000_000L, 7_000_000L, PublicListOrder.LATEST_CONFIRMED));

        assertAll(
                () -> assertEquals(1_000, both.count()),
                () -> assertTrue(both.countCapped()),
                () -> assertEquals(matching.subList(980, 1_000), codes(both)),
                () -> assertFalse(both.hasNext()),
                () -> assertEquals(1, dear.count()),
                () -> assertFalse(dear.countCapped()),
                () -> assertEquals(1, otherWard.count()));
    }

    /** listing-search BR-2 (SV-391 item 3): a listing without a place is left out of a ward filter, without a failure. */
    @Test
    void publicListings_wardFilter_listingWithoutPlaceLeftOut() {
        UnitSnapshot haiVan = snapshotIn(HAI_VAN);
        String withPlace = shown(today.minusDays(2), NOW, haiVan);
        String withoutPlace = shown(today.minusDays(1), NOW, new UnitSnapshot(haiVan.assetTypeOrNull(), null, null,
                null, null, haiVan.bedrooms(), haiVan.bathrooms(), haiVan.areaSqm()));

        ListingPublicListView inWard = service().publicListings(new ListingPublicListQuery(1, null, List.of("20194"),
                null, null, PublicListOrder.LATEST_CONFIRMED));
        ListingPublicListView everywhere = service().publicListings(ListingPublicListQuery.unfiltered(1));

        assertAll(
                () -> assertEquals(List.of(withPlace), codes(inWard)),
                () -> assertEquals(1, inWard.count()),
                () -> assertEquals(List.of(withoutPlace, withPlace), codes(everywhere)));
    }

    /**
     * Spec 4.2 (E07S9-D5; listing-search US-7 AC-1, AC-5, BR-7): a card's three conditions are those of the live version;
     * pets are allowed only for the value ALLOWED, so "not allowed" and "not chosen" are both false, and a newer draft with
     * other choices changes nothing.
     */
    @Test
    void publicListings_conditions_ofTheLiveVersion() {
        RevisionFeatures every = conditions(Pets.ALLOWED, true);
        RevisionFeatures noPets = conditions(Pets.NOT_ALLOWED, true);
        shown(today.minusDays(1), every);
        shown(today.minusDays(2), RevisionFeatures.NONE_CHOSEN);
        shown(today.minusDays(3), noPets);
        shown(today.minusDays(4), every, RevisionFeatures.NONE_CHOSEN);
        shown(today.minusDays(5), RevisionFeatures.NONE_CHOSEN, every);

        ListingPublicListView view = service().publicListings(ListingPublicListQuery.unfiltered(1));

        assertEquals(List.of(List.of(true, true, true), List.of(false, false, false), List.of(true, true, false),
                List.of(true, true, true), List.of(false, false, false)), view.cards().stream()
                .map(card -> List.of(card.noSharedLandlord(), card.flexibleHours(), card.petsAllowed())).toList());
    }

    /** No feature chosen but the pets value, and the landlord not living there and the free hours as told. */
    private static RevisionFeatures conditions(Pets pets, boolean chosen) {
        return new RevisionFeatures(null, false, false, false, null, null, false, false, false, false, false, pets,
                chosen, chosen);
    }

    /** One shown listing whose live version has those features, with a newer draft for each further value. */
    private void shown(LocalDate confirmedOn, RevisionFeatures live, RevisionFeatures... drafts) {
        List<ListingRevision> newer = new ArrayList<>();
        for (RevisionFeatures draft : drafts) {
            newer.add(ListingRevision.load("D" + stored, newer.size() + 2, RevisionStatus.DRAFT, "S1", CREATED, CREATED,
                    new RevisionContent(RevisionFixtures.TITLE, RevisionFixtures.DESCRIPTION, draft), null, null, null,
                    null));
        }
        shown(confirmedOn, NOW, RevisionFixtures.unitSnapshot(),
                new RevisionContent(RevisionFixtures.TITLE, RevisionFixtures.DESCRIPTION, live), newer);
    }

    /** Page 1 of every place, in the default order, filtered by those rents alone. */
    private static ListingPublicListQuery rentsOf(Long fromOrNull, Long toOrNull) {
        return new ListingPublicListQuery(1, null, List.of(), fromOrNull, toOrNull, PublicListOrder.LATEST_CONFIRMED);
    }

    /** {@code count} shown listings confirmed yesterday, each put live one second before the previous: the list's order. */
    private List<String> shownInOrder(int count) {
        List<String> codes = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            codes.add(shown(today.minusDays(1), NOW.minusSeconds(index)));
        }
        return codes;
    }

    private String shown(LocalDate confirmedOn, Instant liveAt) {
        return shown(confirmedOn, liveAt, RevisionFixtures.unitSnapshot());
    }

    /**
     * One shown listing with its own unit and agreement: stored Published with its live revision 1 put live at
     * {@code liveAt}, its publication row, E05 allowing with the snapshot's terms, the unit available, a valid
     * confirmation of that day. Codes rise with each listing stored, so a tie of date and live time orders as stored.
     */
    private String shown(LocalDate confirmedOn, Instant liveAt, UnitSnapshot snapshot) {
        return shown(confirmedOn, liveAt, snapshot, RevisionFixtures.completeContent(), List.of());
    }

    /** As {@link #shown(LocalDate, Instant, UnitSnapshot)}, live with that content, beside those newer revisions. */
    private String shown(LocalDate confirmedOn, Instant liveAt, UnitSnapshot snapshot, RevisionContent content,
                         List<ListingRevision> newer) {
        int number = stored++;
        String listingId = "L%05d".formatted(number);
        ListingCode code = ListingCode.of(codeOf(number));
        ListingRevision live = ListingRevision.load("R" + number, 1, RevisionStatus.LIVE, "S1", CREATED, CREATED,
                content, RevisionFixtures.inEffectTerms(), snapshot, CREATED, "S1", null, liveAt, null, true);
        List<ListingRevision> revisions = new ArrayList<>(List.of(live));
        revisions.addAll(newer);
        Listing listing = Listing.load(listingId, code, unitOf(code.value()), TransactionType.LONG_TERM_RENT,
                agreementOf(code.value()), ListingState.PUBLISHED, "S1", CREATED, CREATED, 7L, revisions);
        listings.put(listing);
        listings.putPublication(ListingPublication.of(listing, live).orElseThrow());
        rights.review(review(unitOf(code.value()), agreementOf(code.value()), true, List.of()));
        units.availability(new UnitAvailabilityFacts(unitOf(code.value()), "P101", "AVAILABLE", false));
        listings.putFreshness(listingId, new FreshnessSummary(confirmedOn, true), null);
        return code.value();
    }

    /**
     * One shown listing as {@link #shown(LocalDate, Instant, UnitSnapshot)} makes it, at that monthly rent on both sides
     * (E07S8-P17): the revision's terms are {@code RevisionFixtures.inEffectTerms()} and E05's terms
     * {@code DisplayConditionsAssemblerTest.snapshotTerms()}, each with only the rent changed, so the published terms
     * still equal E05's and the listing stays shown.
     */
    private String shown(LocalDate confirmedOn, Instant liveAt, UnitSnapshot snapshot, long monthlyRent) {
        return shown(confirmedOn, liveAt, snapshot, monthlyRent, null);
    }

    /** As {@link #shown(LocalDate, Instant, UnitSnapshot, long)}, with a last monthly fee of that amount when given. */
    private String shown(LocalDate confirmedOn, Instant liveAt, UnitSnapshot snapshot, long monthlyRent,
                         Long monthlyFeeOrNull) {
        RevisionTerms revisionTerms = RevisionFixtures.inEffectTerms();
        List<RevisionTerms.Fee> fees = new ArrayList<>(revisionTerms.fees());
        AgreementTermsFacts.Terms e05Terms = DisplayConditionsAssemblerTest.snapshotTerms();
        List<AgreementTermsFacts.Fee> e05Fees = new ArrayList<>(e05Terms.fees());
        if (monthlyFeeOrNull != null) {
            fees.add(new RevisionTerms.Fee("Quản lý", FeeBasis.AMOUNT, monthlyFeeOrNull, ChargeUnit.PER_MONTH));
            e05Fees.add(new AgreementTermsFacts.Fee("Quản lý", "AMOUNT", monthlyFeeOrNull, "PER_MONTH"));
        }
        RevisionTerms terms = new RevisionTerms(revisionTerms.source(), revisionTerms.pendingStartDateOrNull(),
                revisionTerms.capturedAt(), monthlyRent, revisionTerms.deposit(), revisionTerms.minimumTermMonths(),
                revisionTerms.paymentPeriodMonths(), fees);
        AgreementTermsFacts.Terms inEffect = new AgreementTermsFacts.Terms(monthlyRent,
                e05Terms.depositBasisOrNull(), e05Terms.depositMonthsOrNull(), e05Terms.depositAmountOrNull(),
                e05Terms.minimumTermMonthsOrNull(), e05Terms.paymentPeriodMonthsOrNull(), e05Fees);
        int number = stored++;
        String listingId = "L%05d".formatted(number);
        ListingCode code = ListingCode.of(codeOf(number));
        ListingRevision live = ListingRevision.load("R" + number, 1, RevisionStatus.LIVE, "S1", CREATED, CREATED,
                RevisionFixtures.completeContent(), terms, snapshot, CREATED, "S1", null, liveAt, null, true);
        Listing listing = Listing.load(listingId, code, unitOf(code.value()), TransactionType.LONG_TERM_RENT,
                agreementOf(code.value()), ListingState.PUBLISHED, "S1", CREATED, CREATED, 7L, List.of(live));
        listings.put(listing);
        listings.putPublication(ListingPublication.of(listing, live).orElseThrow());
        rights.review(review(unitOf(code.value()), agreementOf(code.value()), true, List.of(), inEffect));
        units.availability(new UnitAvailabilityFacts(unitOf(code.value()), "P101", "AVAILABLE", false));
        listings.putFreshness(listingId, new FreshnessSummary(confirmedOn, true), null);
        return code.value();
    }

    /** {@code RevisionFixtures.unitSnapshot()} with only its province and ward taken from that catalog ward. */
    private static UnitSnapshot snapshotIn(WardFacts ward) {
        UnitSnapshot snapshot = RevisionFixtures.unitSnapshot();
        return new UnitSnapshot(snapshot.assetTypeOrNull(), ward.provinceCode(), ward.provinceName(), ward.wardCode(),
                ward.wardName(), snapshot.bedrooms(), snapshot.bathrooms(), snapshot.areaSqm());
    }

    private static List<Long> rents(ListingPublicListView view) {
        return view.cards().stream().map(card -> card.terms().monthlyRent()).toList();
    }

    /** A well-formed code from the number, rising with it: {@code TD-2222-2222}, {@code TD-2222-2223}, ... */
    private static String codeOf(int number) {
        StringBuilder digits = new StringBuilder();
        int rest = number;
        for (int index = 0; index < 8; index++) {
            digits.insert(0, ListingCode.ALPHABET.charAt(rest % ListingCode.ALPHABET.length()));
            rest /= ListingCode.ALPHABET.length();
        }
        return "TD-" + digits.substring(0, 4) + "-" + digits.substring(4);
    }

    private static String unitOf(String code) {
        return "U-" + code;
    }

    private static String agreementOf(String code) {
        return "A-" + code;
    }

    private static List<String> codes(ListingPublicListView view) {
        return view.cards().stream().map(ListingPublicCardView::code).toList();
    }

    private static AdvertisingReviewFacts review(String unitId, String agreementId, boolean allowed,
                                                 List<String> groups) {
        return new AdvertisingReviewFacts(unitId, agreementId, false, allowed, groups, null, true, true,
                DisplayConditionsAssemblerTest.snapshotTerms(), null, null);
    }

    /** As {@link #review(String, String, boolean, List)}, with those terms in effect at E05. */
    private static AdvertisingReviewFacts review(String unitId, String agreementId, boolean allowed,
                                                 List<String> groups, AgreementTermsFacts.Terms inEffect) {
        return new AdvertisingReviewFacts(unitId, agreementId, false, allowed, groups, null, true, true, inEffect,
                null, null);
    }
}
