package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.query.ListingSitemapEntryView;
import vn.sunvibe.listing.core.application.query.ListingSitemapView;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.application.shared.external.property.WardFacts;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingPublication;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.ListingUrlWords;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.domain.model.listing.UnitSnapshot;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;
import vn.sunvibe.listing.core.testsupport.StubUnitInventoryPort;
import vn.sunvibe.listing.core.testsupport.StubWardCatalogPort;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.NOW;

/**
 * The sitemap feed's walk (listing-detail E07-S4 spec E07S4-D8): the shown listings after a code, by code, at most 250 an
 * answer, and the code to ask on with only when a 251st exists; hidden candidates change neither; an entry listing
 * cannot read or place fails the whole answer; the catalog is asked once per ward of the entries answered and for no
 * other listing. Every listing of these cases has its own unit and agreement, as in
 * {@code ListingPublicListQueryServiceTest}.
 */
class ListingSitemapQueryServiceTest {

    private static final WardFacts HAI_VAN = new WardFacts("20194", "Hải Vân", "WARD", "48", "Đà Nẵng");
    private static final WardFacts HOA_VANG = new WardFacts("20196", "Hòa Vang", "COMMUNE", "48", "Đà Nẵng");
    private static final String HAI_VAN_WORDS = ListingUrlWords.of("APARTMENT", 2, "WARD", "Hải Vân").value();

    private final World world = new World();

    /** The entries come by code, whatever the order they were stored, put live or confirmed in, with their five fields. */
    @Test
    void sitemapEntries_shownListings_codeOrderWithTheirFields() {
        world.shown(9, HOA_VANG, NOW);
        world.shown(2, HAI_VAN, NOW.plusSeconds(60));
        world.shown(5, HAI_VAN, NOW.minusSeconds(60));

        ListingSitemapView view = world.service().sitemapEntries(null);

        assertAll(
                () -> assertEquals(List.of(
                        new ListingSitemapEntryView(codeOf(2), HAI_VAN_WORDS, NOW.plusSeconds(60), "48", "20194"),
                        new ListingSitemapEntryView(codeOf(5), HAI_VAN_WORDS, NOW.minusSeconds(60), "48", "20194"),
                        new ListingSitemapEntryView(codeOf(9),
                                ListingUrlWords.of("APARTMENT", 2, "COMMUNE", "Hòa Vang").value(), NOW, "48", "20196")),
                        view.entries()),
                () -> assertNull(view.nextAfterOrNull()));
    }

    /** E07S4-D8: exactly 250 shown listings are one full answer, and it is the last one. */
    @Test
    void sitemapEntries_twoHundredFiftyShown_oneAnswerNextAfterNull() {
        IntStream.range(0, 250).forEach(world::shown);

        ListingSitemapView view = world.service().sitemapEntries(null);

        assertAll(
                () -> assertEquals(codes(0, 250), codes(view)),
                () -> assertNull(view.nextAfterOrNull()));
    }

    /** E07S4-D8: with a 251st the first answer names its own 250th code, and the second holds the one listing left. */
    @Test
    void sitemapEntries_twoHundredFiftyOneShown_twoAnswers() {
        IntStream.range(0, 251).forEach(world::shown);

        ListingSitemapView first = world.service().sitemapEntries(null);
        ListingSitemapView second = world.service().sitemapEntries(first.nextAfterOrNull());

        assertAll(
                () -> assertEquals(codes(0, 250), codes(first)),
                () -> assertEquals(codeOf(249), first.nextAfterOrNull()),
                () -> assertEquals(List.of(codeOf(250)), codes(second)),
                () -> assertNull(second.nextAfterOrNull()));
    }

    /**
     * US-5 AC-1, listing BR-4 (E07S4-D8): hidden candidates before, between and after the shown ones, more than a chunk of
     * them in a row included, change no entry and no code to ask on with, in any answer of the walk.
     */
    @Test
    void sitemapEntries_hiddenCandidatesAdded_sameEntriesAndNextAfter() {
        for (int shown : List.of(3, 260)) {
            World without = new World();
            World with = new World();
            for (int index = 0; index < shown; index++) {
                // the shown codes are ten apart, and far apart in the middle
                int number = 1_000 + 10 * index + (index < shown / 2 ? 0 : 5_000);
                without.shown(number);
                with.shown(number);
                with.hidden(number + 5);
            }
            IntStream.range(0, 3).forEach(with::hidden);
            IntStream.range(3_000, 3_300).forEach(number -> with.hidden(number + 1_000));
            IntStream.range(90_000, 90_003).forEach(with::hidden);

            List<ListingSitemapView> expected = without.walk();
            List<ListingSitemapView> walked = with.walk();

            assertAll(shown + " shown",
                    () -> assertEquals(shown == 3 ? List.of(3) : List.of(250, 10),
                            expected.stream().map(view -> view.entries().size()).toList(), "without hidden ones"),
                    () -> assertEquals(expected.stream().map(ListingSitemapQueryServiceTest::codes).toList(),
                            walked.stream().map(ListingSitemapQueryServiceTest::codes).toList()),
                    () -> assertEquals(expected, walked, "every field and every code to ask on with"));
        }
    }

    /** E07S4-D8: the code asked after need not be shown, nor exist: the answer is the shown listings after it. */
    @Test
    void sitemapEntries_afterHiddenOrUnknownCode_shownAfterIt() {
        List.of(10, 20, 30).forEach(world::shown);
        world.hidden(15);

        assertAll(
                () -> assertEquals(List.of(codeOf(20), codeOf(30)), codes(world.service().sitemapEntries(codeOf(10)))),
                () -> assertEquals(List.of(codeOf(20), codeOf(30)), codes(world.service().sitemapEntries(codeOf(15))),
                        "after a hidden code"),
                () -> assertEquals(List.of(codeOf(20), codeOf(30)), codes(world.service().sitemapEntries(codeOf(17))),
                        "after an unknown code"),
                () -> assertEquals(List.of(), codes(world.service().sitemapEntries(codeOf(30)))),
                () -> assertNull(world.service().sitemapEntries(codeOf(30)).nextAfterOrNull()));
    }

    /** E07S13-D9, E07S4-D8: one candidate whose facts cannot be read fails the answer: no partial list. */
    @Test
    void sitemapEntries_unreadableCandidate_failsAll() {
        IntStream.range(0, 3).forEach(world::shown);
        world.unreadable(3);

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> world.service().sitemapEntries(null));

        assertFalse(failure.getMessage().contains(codeOf(3)), "the message names no code");
    }

    /** E07S1-D2: the ward of an entry that the catalog does not hold, or holds in another province, fails the answer. */
    @Test
    void sitemapEntries_wardOfAnEntryUnknown_failsAll() {
        world.shown(1);
        world.shown(2, new WardFacts("20197", "Sơn Trà", "WARD", "48", "Đà Nẵng"), NOW);

        assertThrows(IllegalStateException.class, () -> world.service().sitemapEntries(null), "not in the catalog");
        world.wards.ward(new WardFacts("20197", "Sơn Trà", "WARD", "79", "Hồ Chí Minh"));
        assertThrows(IllegalStateException.class, () -> world.service().sitemapEntries(null), "in another province");
    }

    /**
     * E07S4-D8: the ward of a hidden candidate and that of the 251st shown listing are not read: neither is part of the
     * answer, and the catalog holds neither, so a read of one would fail it (as it does when the 251st is an entry).
     */
    @Test
    void sitemapEntries_hiddenCandidateWard_neverRead() {
        IntStream.range(0, 250).forEach(world::shown);
        world.shown(300, new WardFacts("20198", "Ngũ Hành Sơn", "WARD", "48", "Đà Nẵng"), NOW);
        world.shown(260, new WardFacts("20197", "Sơn Trà", "WARD", "48", "Đà Nẵng"), NOW);
        world.hide(260);

        ListingSitemapView first = world.service().sitemapEntries(null);
        List<String> wardsOfFirst = world.wards.calls();

        assertAll(
                () -> assertEquals(codeOf(249), first.nextAfterOrNull()),
                () -> assertEquals(List.of("ward 20194"), wardsOfFirst),
                () -> assertThrows(IllegalStateException.class,
                        () -> world.service().sitemapEntries(first.nextAfterOrNull())),
                () -> assertEquals(List.of("ward 20194", "ward 20198"), world.wards.calls()));
    }

    /** E07S4-D8: the catalog is asked once per distinct ward of the entries, however many listings lie in it. */
    @Test
    void sitemapEntries_sameWardTwice_catalogReadOnce() {
        world.shown(1, HAI_VAN, NOW);
        world.shown(2, HOA_VANG, NOW);
        world.shown(3, HAI_VAN, NOW);
        world.shown(4, HOA_VANG, NOW);

        ListingSitemapView view = world.service().sitemapEntries(null);

        assertAll(
                () -> assertEquals(4, view.entries().size()),
                () -> assertEquals(List.of("ward 20194", "ward 20196"), world.wards.calls()));
    }

    /** E07S4-D7: the stored time of the last public change; the put-live time for a row written without one. */
    @Test
    void sitemapEntries_lastChangedAt_storedTimeElseWentLiveAt() {
        world.shown(1);
        world.shown(2);
        world.listings.putPublicChangedAt(listingIdOf(1), NOW.plusSeconds(3_600));

        ListingSitemapView view = world.service().sitemapEntries(null);

        assertEquals(List.of(NOW.plusSeconds(3_600), NOW),
                view.entries().stream().map(ListingSitemapEntryView::lastChangedAt).toList());
    }

    /** A legacy unit without a place: both codes null, the words without a ward, no read of the catalog. */
    @Test
    void sitemapEntries_noPlace_wordsWithoutWard() {
        world.shown(1, null, NOW);

        ListingSitemapView view = world.service().sitemapEntries(null);

        assertAll(
                () -> assertEquals(List.of(new ListingSitemapEntryView(codeOf(1),
                        ListingUrlWords.of("APARTMENT", 2, null, null).value(), NOW, null, null)), view.entries()),
                () -> assertEquals(List.of(), world.wards.calls()));
    }

    private static List<String> codes(ListingSitemapView view) {
        return view.entries().stream().map(ListingSitemapEntryView::code).toList();
    }

    private static List<String> codes(int from, int to) {
        return IntStream.range(from, to).mapToObj(ListingSitemapQueryServiceTest::codeOf).toList();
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

    /** Falls as the code rises, so an order by id is never the order by code. */
    private static String listingIdOf(int number) {
        return "L%06d".formatted(999_999 - number);
    }

    private static String unitOf(int number) {
        return "U" + number;
    }

    private static String agreementOf(int number) {
        return "A" + number;
    }

    private static AdvertisingReviewFacts review(int number, boolean allowed, List<String> groups) {
        return new AdvertisingReviewFacts(unitOf(number), agreementOf(number), false, allowed, groups, null, true, true,
                DisplayConditionsAssemblerTest.snapshotTerms(), null, null);
    }

    /** The listings, E05's and property's answers and the ward catalog the service reads. */
    private static final class World {

        final InMemoryListingRepository listings = new InMemoryListingRepository();
        final StubWardCatalogPort wards = new StubWardCatalogPort().ward(HAI_VAN).ward(HOA_VANG);
        private final StubUnitInventoryPort units = new StubUnitInventoryPort();
        private final StubAdvertisingRightPort rights = new StubAdvertisingRightPort().unitsFrom(units);
        private final LocalDate confirmedOn = FreshnessPolicy.today(Instant.now()).minusDays(1);

        ListingSitemapQueryService service() {
            return new ListingSitemapQueryService(listings, new DisplayConditionsAssembler(rights, units, listings),
                    wards);
        }

        /** Every answer from the first to the one without a code to ask on with. */
        List<ListingSitemapView> walk() {
            List<ListingSitemapView> views = new ArrayList<>();
            String after = null;
            do {
                ListingSitemapView view = service().sitemapEntries(after);
                views.add(view);
                after = view.nextAfterOrNull();
            } while (after != null);
            return views;
        }

        void shown(int number) {
            shown(number, HAI_VAN, NOW);
        }

        /** A listing every display condition of which holds, put live at that time, in that ward or without a place. */
        void shown(int number, WardFacts wardOrNull, Instant liveAt) {
            UnitSnapshot fixture = RevisionFixtures.unitSnapshot();
            UnitSnapshot snapshot = wardOrNull == null
                    ? new UnitSnapshot(fixture.assetTypeOrNull(), null, null, null, null, fixture.bedrooms(),
                    fixture.bathrooms(), fixture.areaSqm())
                    : new UnitSnapshot(fixture.assetTypeOrNull(), wardOrNull.provinceCode(), wardOrNull.provinceName(),
                    wardOrNull.wardCode(), wardOrNull.wardName(), fixture.bedrooms(), fixture.bathrooms(),
                    fixture.areaSqm());
            ListingRevision live = ListingRevision.load("R" + number, 1, RevisionStatus.LIVE, "S1", CREATED, CREATED,
                    RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), snapshot, CREATED, "S1", null,
                    liveAt, null, true);
            Listing listing = Listing.load(listingIdOf(number), ListingCode.of(codeOf(number)), unitOf(number),
                    TransactionType.LONG_TERM_RENT, agreementOf(number), ListingState.PUBLISHED, "S1", CREATED, CREATED,
                    7L, List.of(live));
            listings.put(listing);
            listings.putPublication(ListingPublication.of(listing, live).orElseThrow());
            listings.putFreshness(listing.id(), new FreshnessSummary(confirmedOn, true), null);
            rights.review(review(number, true, List.of()));
            units.availability(new UnitAvailabilityFacts(unitOf(number), "P101", "AVAILABLE", false));
        }

        /** A candidate of the feed that a display condition hides. */
        void hidden(int number) {
            shown(number);
            hide(number);
        }

        /** Hides a shown listing by its unit for an even number, by E05 for an odd one. */
        void hide(int number) {
            if (number % 2 == 0) {
                units.availability(new UnitAvailabilityFacts(unitOf(number), "P101", "OCCUPIED", false));
            } else {
                rights.review(review(number, false, List.of("SUSPENDED")));
            }
        }

        /** A candidate for which E05 answers a reason group listing does not know. */
        void unreadable(int number) {
            shown(number);
            rights.review(review(number, false, List.of("SOMETHING_NEW")));
        }
    }
}
