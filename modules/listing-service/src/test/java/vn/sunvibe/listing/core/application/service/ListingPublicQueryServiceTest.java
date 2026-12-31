package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.ListingPublicView;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementTermsFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitAgreementPair;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitDisplayFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.application.shared.external.property.WardFacts;
import vn.sunvibe.listing.core.application.shared.external.survey.VisitDatePort;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingPublication;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.domain.model.listing.UnitSnapshot;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoCopyRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.ReadyPhotos;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;
import vn.sunvibe.listing.core.testsupport.StubUnitInventoryPort;
import vn.sunvibe.listing.core.testsupport.StubVisitDatePort;
import vn.sunvibe.listing.core.testsupport.StubWardCatalogPort;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CODE;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.NOW;

/**
 * The anonymous public read (listing-publish E06-S7 spec E06S7-D5; criteria PB-5, PB-6 unit part; US-5 AC-5, US-7 AC-7):
 * the publication row by its code, the listing stored Published, then E06-S6's facts read without a lock and the rule of
 * a shown revision; every hidden case is the one "not found", and a fact listing cannot read is not caught (fail
 * closed). The answer carries the Vietnam date the revision went live and the date of the latest valid confirmation,
 * and the KT-1 visit date of the unit's usable sources (listing-detail E07-S3 spec E07S3-D8, D9).
 */
class ListingPublicQueryServiceTest {

    private static final String LISTING = "01JFQ9P0000000000000000001";
    private static final String AGREEMENT = "01AGREEMENT000000000000001";
    private static final String UNIT = "01UNIT00000000000000000001";

    /**
     * The fixture's ward 20194 as the catalog holds it, under another name than the snapshot's "Phường Hải Châu", so a
     * test sees which source answered (listing-detail E07-S1 spec 8.3 E-4).
     */
    private static final WardFacts HAI_VAN = new WardFacts("20194", "Hải Vân", "WARD", "48", "Đà Nẵng");

    private final InMemoryListingRepository listings = new InMemoryListingRepository();
    private final StubUnitInventoryPort units = new StubUnitInventoryPort();
    private final StubAdvertisingRightPort rights = new StubAdvertisingRightPort().unitsFrom(units);
    private final StubWardCatalogPort wards = new StubWardCatalogPort().ward(HAI_VAN);
    private final LocalDate confirmedOn = FreshnessPolicy.today(Instant.now()).minusDays(3);

    private ListingPublicQueryService service() {
        return new ListingPublicQueryService(listings, new DisplayConditionsAssembler(rights, units, listings), wards,
                new VisitDateAssembler(new StubVisitDatePort()), ShownPhotosAssemblerTest.noPhoto());
    }

    /** {@link #service()} reading the visit dates through the port given. */
    private ListingPublicQueryService service(VisitDatePort visitDates) {
        return new ListingPublicQueryService(listings, new DisplayConditionsAssembler(rights, units, listings), wards,
                new VisitDateAssembler(visitDates), ShownPhotosAssemblerTest.noPhoto());
    }

    /** PB-1 unit part: every condition holding answers the public data, the live date and the confirmation date. */
    @Test
    void publicListing_everyConditionHolds_publicDataAndDates() {
        ListingPublication publication = world(ListingState.PUBLISHED);

        ListingPublicView view = service().publicListing(CODE.value());

        assertAll(
                () -> assertEquals(List.of(CODE.value(), "LONG_TERM_RENT", "APARTMENT", "48", "20194"), List.of(
                        view.code(), view.transactionType(), view.propertyTypeOrNull(), view.provinceCodeOrNull(),
                        view.wardCodeOrNull())),
                () -> assertEquals(List.of(2, 1), List.of(view.bedrooms(), view.bathrooms())),
                () -> assertEquals(32.5, view.areaSqm()),
                () -> assertEquals(publication.terms(), view.terms()),
                () -> assertEquals(List.of(RevisionFixtures.TITLE, RevisionFixtures.DESCRIPTION),
                        List.of(view.title(), view.description())),
                () -> assertEquals(RevisionFixtures.EVERY_FEATURE, view.features()),
                () -> assertEquals(FreshnessPolicy.today(NOW), view.liveOn()),
                () -> assertEquals(confirmedOn, view.lastConfirmedOn()));
    }

    /** US-5 AC-5: no publication row for the code: the one "not found". */
    @Test
    void publicListing_noPublication_notFound() {
        world(ListingState.PUBLISHED);

        assertThrows(ListingNotFoundException.class, () -> service().publicListing("TD-2222-2222"));
    }

    /** E06S7-D5 step (2): a row whose listing is stored in another state is hidden, and E05 and property are not read. */
    @Test
    void publicListing_storedNotPublished_notFoundReadsNoE05OrProperty() {
        world(ListingState.PAUSED);

        assertThrows(ListingNotFoundException.class, () -> service().publicListing(CODE.value()));
        assertEquals(List.of(List.of(), List.of()), List.of(rights.calls(), units.calls()));
    }

    /** PB-6, listing BR-4 (b): E05 does not allow advertising the unit now (a suspension): hidden. */
    @Test
    void publicListing_e05NotAllowed_notFound() {
        world(ListingState.PUBLISHED);
        rights.review(review(false, List.of("SUSPENDED"), DisplayConditionsAssemblerTest.snapshotTerms()));

        assertThrows(ListingNotFoundException.class, () -> service().publicListing(CODE.value()));
    }

    /** Listing BR-4 (c): the terms in effect differ from the row's: hidden. */
    @Test
    void publicListing_termsInEffectDiffer_notFound() {
        world(ListingState.PUBLISHED);
        AgreementTermsFacts.Terms changed = DisplayConditionsAssemblerTest.snapshotTerms();
        rights.review(review(true, List.of(), new AgreementTermsFacts.Terms(9_000_000L, changed.depositBasisOrNull(),
                changed.depositMonthsOrNull(), changed.depositAmountOrNull(), changed.minimumTermMonthsOrNull(),
                changed.paymentPeriodMonthsOrNull(), changed.fees())));

        assertThrows(ListingNotFoundException.class, () -> service().publicListing(CODE.value()));
    }

    /** PB-5, listing BR-4 (d), listing-publish BR-15: an intake entry says the availability differs: hidden. */
    @Test
    void publicListing_availabilityDiffers_notFound() {
        world(ListingState.PUBLISHED);
        units.availability(new UnitAvailabilityFacts(UNIT, "P101", "AVAILABLE", true));

        assertThrows(ListingNotFoundException.class, () -> service().publicListing(CODE.value()));
    }

    /** Listing BR-4 (e), US-6 AC-4: the deadline of the latest valid confirmation has passed: hidden. */
    @Test
    void publicListing_freshnessDeadlinePassed_notFound() {
        world(ListingState.PUBLISHED);
        listings.putFreshness(LISTING, new FreshnessSummary(FreshnessPolicy.today(Instant.now()).minusDays(15), true),
                null);

        assertThrows(ListingNotFoundException.class, () -> service().publicListing(CODE.value()));
    }

    /** PB-26 unit part (E06S1-D9): an E05 group listing does not know is not caught; never a view, never the 404. */
    @Test
    void publicListing_unknownE05Group_passesThrough() {
        world(ListingState.PUBLISHED);
        rights.review(review(false, List.of("SOMETHING_NEW"), DisplayConditionsAssemblerTest.snapshotTerms()));

        assertThrows(IllegalStateException.class, () -> service().publicListing(CODE.value()));
    }

    /** PB-26: an availability code listing does not know is not caught. */
    @Test
    void publicListing_unknownAvailability_passesThrough() {
        world(ListingState.PUBLISHED);
        units.availability(new UnitAvailabilityFacts(UNIT, "P101", "RESERVED", false));

        assertThrows(IllegalStateException.class, () -> service().publicListing(CODE.value()));
    }

    /** PB-26: a terms code of E05's in effect that listing does not know is not caught. */
    @Test
    void publicListing_unknownTermsCode_passesThrough() {
        world(ListingState.PUBLISHED);
        AgreementTermsFacts.Terms known = DisplayConditionsAssemblerTest.snapshotTerms();
        rights.review(review(true, List.of(), new AgreementTermsFacts.Terms(known.monthlyRentOrNull(), "WEEKS",
                known.depositMonthsOrNull(), known.depositAmountOrNull(), known.minimumTermMonthsOrNull(),
                known.paymentPeriodMonthsOrNull(), known.fees())));

        assertThrows(IllegalStateException.class, () -> service().publicListing(CODE.value()));
    }

    /** PB-26: a port that throws is not caught; the same exception reaches the caller. */
    @Test
    void publicListing_portThrows_passesThrough() {
        world(ListingState.PUBLISHED);
        IllegalArgumentException down = new IllegalArgumentException("E05 down");
        StubAdvertisingRightPort failing = new StubAdvertisingRightPort() {
            @Override
            public UnitDisplayFacts displayFacts(Collection<UnitAgreementPair> pairs, Instant now) {
                throw down;
            }
        };
        ListingPublicQueryService service = new ListingPublicQueryService(listings,
                new DisplayConditionsAssembler(failing, units, listings), wards,
                new VisitDateAssembler(new StubVisitDatePort()), ShownPhotosAssemblerTest.noPhoto());

        assertSame(down, assertThrows(IllegalArgumentException.class, () -> service.publicListing(CODE.value())));
    }

    /**
     * listing-detail E07-S1 spec E07S1-D2, D3: a shown listing's answer carries the URL words built from its type, its
     * bedrooms and the catalog's ward, and the catalog's province and ward names and ward kind, read once.
     */
    @Test
    void publicListing_wardInCatalog_wordsAndNames() {
        world(ListingState.PUBLISHED);

        ListingPublicView view = service().publicListing(CODE.value());

        assertAll(
                () -> assertEquals("can-ho-chung-cu-2-phong-ngu-phuong-hai-van", view.urlWords()),
                () -> assertEquals(List.of("Đà Nẵng", "Hải Vân", "WARD"), List.of(view.provinceNameOrNull(),
                        view.wardNameOrNull(), view.wardTypeOrNull())),
                () -> assertEquals(List.of("ward 20194"), wards.calls()));
    }

    /**
     * E07S1-D2: the catalog is read only after every display check passed, so a hidden listing (stored in another state,
     * or with no publication row) costs no catalog read and its 404 stays the same.
     */
    @Test
    void publicListing_hidden_noCatalogRead() {
        world(ListingState.PAUSED);

        assertThrows(ListingNotFoundException.class, () -> service().publicListing(CODE.value()));
        assertThrows(ListingNotFoundException.class, () -> service().publicListing("TD-2222-2222"));
        assertEquals(List.of(), wards.calls());
    }

    /** E07S1-D2: a listing stored Published but hidden by a display condition costs no catalog read either. */
    @Test
    void publicListing_hiddenByDisplayCondition_noCatalogRead() {
        world(ListingState.PUBLISHED);
        rights.review(review(false, List.of("SUSPENDED"), DisplayConditionsAssemblerTest.snapshotTerms()));

        assertThrows(ListingNotFoundException.class, () -> service().publicListing(CODE.value()));
        assertEquals(List.of(), wards.calls());
    }

    /** E07S1-D2: a shown listing's ward the catalog does not know fails closed, its message naming no code. */
    @Test
    void publicListing_wardUnknown_failsClosed() {
        world(ListingState.PUBLISHED);
        ListingPublicQueryService service = new ListingPublicQueryService(listings,
                new DisplayConditionsAssembler(rights, units, listings), new StubWardCatalogPort(),
                new VisitDateAssembler(new StubVisitDatePort()), ShownPhotosAssemblerTest.noPhoto());

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> service.publicListing(CODE.value()));

        assertEquals(List.of(false, false), List.of(failure.getMessage().contains("20194"),
                failure.getMessage().contains(CODE.value())));
    }

    /** E07S1-D2: a catalog ward that lies in another province than the publication's fails closed. */
    @Test
    void publicListing_wardOfAnotherProvince_failsClosed() {
        world(ListingState.PUBLISHED);
        wards.ward(new WardFacts("20194", "Hải Vân", "WARD", "79", "Hồ Chí Minh"));

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> service().publicListing(CODE.value()));

        assertEquals(List.of(false, false), List.of(failure.getMessage().contains("20194"),
                failure.getMessage().contains(CODE.value())));
    }

    /**
     * E07S1-D2, D4: a legacy unit without a ward reads no catalog: no names, and words of its recorded 0 bedrooms only.
     */
    @Test
    void publicListing_noWardCode_noCatalogReadNullNames() {
        world(ListingState.PUBLISHED, new UnitSnapshot(null, null, null, null, null, 0, 1, 32.5));

        ListingPublicView view = service().publicListing(CODE.value());

        assertAll(
                () -> assertEquals("0-phong-ngu", view.urlWords()),
                () -> assertEquals(Arrays.asList(null, null, null), Arrays.asList(view.provinceNameOrNull(),
                        view.wardNameOrNull(), view.wardTypeOrNull())),
                () -> assertEquals(List.of(), wards.calls()));
    }

    /**
     * listing-detail E07-S3 spec E07S3-D8, D9 (KT-1): a shown listing's answer carries the visit date survey answers for
     * its unit's usable sources, read once with those ids.
     */
    @Test
    void publicListing_usableSource_surveyVisitedOn() {
        world(ListingState.PUBLISHED);
        units.availability(new UnitAvailabilityFacts(UNIT, "P101", "AVAILABLE", false, List.of("01REV1")));
        StubVisitDatePort visitDates = new StubVisitDatePort().withDate("01REV1", LocalDate.of(2026, 11, 20));

        ListingPublicView view = service(visitDates).publicListing(CODE.value());

        assertAll(
                () -> assertEquals(LocalDate.of(2026, 11, 20), view.surveyVisitedOnOrNull()),
                () -> assertEquals(List.of(List.of("01REV1")), visitDates.calls()));
    }

    /** E07S3-D9: a unit with no usable source answers no date, and survey is not asked. */
    @Test
    void publicListing_noUsableSource_nullNoCall() {
        world(ListingState.PUBLISHED);
        StubVisitDatePort visitDates = new StubVisitDatePort();

        ListingPublicView view = service(visitDates).publicListing(CODE.value());

        assertAll(
                () -> assertNull(view.surveyVisitedOnOrNull()),
                () -> assertEquals(List.of(), visitDates.calls()));
    }

    /** E07S3-D8: a failure of the visit date read is not caught; the same exception leaves the read. */
    @Test
    void publicListing_portFails_propagates() {
        world(ListingState.PUBLISHED);
        units.availability(new UnitAvailabilityFacts(UNIT, "P101", "AVAILABLE", false, List.of("01REV1")));
        IllegalStateException down = new IllegalStateException("the visit date read failed");
        ListingPublicQueryService service = service(revisionIds -> {
            throw down;
        });

        assertSame(down, assertThrows(IllegalStateException.class, () -> service.publicListing(CODE.value())));
    }

    /**
     * E07S3-D8: survey is read only after every display check passed. A listing stored Paused with its publication row
     * (as {@code publicListing_storedNotPublished_notFoundReadsNoE05OrProperty} builds it, in a world of its own, since one
     * repository holds one listing of an id) and one hidden by E05 (as {@code publicListing_e05NotAllowed_notFound}) cost
     * no visit date read, though their unit has usable sources, so a read would carry ids.
     */
    @Test
    void publicListing_hidden_noVisitDateRead() {
        StubVisitDatePort visitDates = new StubVisitDatePort().withDate("01REV1", LocalDate.of(2026, 11, 20));
        ListingPublicQueryServiceTest paused = new ListingPublicQueryServiceTest();
        paused.world(ListingState.PAUSED);
        paused.units.availability(new UnitAvailabilityFacts(UNIT, "P101", "AVAILABLE", false, List.of("01REV1")));
        assertThrows(ListingNotFoundException.class, () -> paused.service(visitDates).publicListing(CODE.value()));
        int pausedCalls = visitDates.calls().size();
        world(ListingState.PUBLISHED);
        units.availability(new UnitAvailabilityFacts(UNIT, "P101", "AVAILABLE", false, List.of("01REV1")));
        rights.review(review(false, List.of("SUSPENDED"), DisplayConditionsAssemblerTest.snapshotTerms()));

        assertThrows(ListingNotFoundException.class, () -> service(visitDates).publicListing(CODE.value()));

        assertEquals(List.of("paused 0", "E05 not allowed 0"), List.of("paused " + pausedCalls,
                "E05 not allowed " + (visitDates.calls().size() - pausedCalls)));
    }

    /**
     * listing-publish E06-S14 spec 5.6: the shown photos in their order with their cover and the earliest day, asked with
     * the permission of the one answer E05 gave. The view's text names none of it.
     */
    @Test
    void publicListing_livePhotos_viewHoldsThemInOrder() {
        world(ListingState.PUBLISHED);
        InMemoryListingPhotoCopyRepository copies = livePhotos();
        ListingPublicQueryService service = service(new ShownPhotosAssembler(copies, ShownPhotosAssemblerTest.ON));

        ListingPublicView both = service.publicListing(CODE.value());
        rights.review(review(true, false));
        ListingPublicView interiorOnly = service.publicListing(CODE.value());
        int asked = rights.calls().size();
        ListingPublicView publicationOff = service().publicListing(CODE.value());

        assertAll(
                () -> assertEquals(List.of(ShownPhotosAssemblerTest.view(2, false), ShownPhotosAssemblerTest.view(3, true)),
                        both.photos()),
                () -> assertEquals(ReadyPhotos.capturedOn(2), both.photosTakenOnOrNull()),
                () -> assertEquals(List.of(ShownPhotosAssemblerTest.view(2, true)), interiorOnly.photos()),
                () -> assertEquals("ListingPublicView[hidden]", both.toString()),
                () -> assertEquals(2, asked, "one question to E05 for each read"),
                () -> assertEquals(List.of(), publicationOff.photos()),
                () -> assertNull(publicationOff.photosTakenOnOrNull()));
    }

    /** The photos of a hidden listing are not read: stored Paused, or hidden by a display condition. */
    @Test
    void publicListing_hiddenListing_photosNotRead() {
        InMemoryListingPhotoCopyRepository copies = livePhotos();
        ListingPublicQueryServiceTest paused = new ListingPublicQueryServiceTest();
        paused.world(ListingState.PAUSED);
        world(ListingState.PUBLISHED);
        units.availability(new UnitAvailabilityFacts(UNIT, "P101", "OCCUPIED", false));

        assertThrows(ListingNotFoundException.class, () -> paused.service(new ShownPhotosAssembler(copies,
                ShownPhotosAssemblerTest.ON)).publicListing(CODE.value()));
        assertThrows(ListingNotFoundException.class, () -> service(new ShownPhotosAssembler(copies,
                ShownPhotosAssemblerTest.ON)).publicListing(CODE.value()));

        assertEquals(List.of(), copies.calls().stream().filter("findPublicPhotos"::equals).toList());
    }

    /** Photo 2 of the bedroom and photo 3 of the outside, the cover, both with a live public copy. */
    private static InMemoryListingPhotoCopyRepository livePhotos() {
        InMemoryListingPhotoRepository photos = new InMemoryListingPhotoRepository();
        InMemoryListingPhotoCopyRepository copies = new InMemoryListingPhotoCopyRepository(photos);
        ReadyPhotos ready = new ReadyPhotos(LISTING, photos, copies);
        ready.in(1, 2, SpaceLabel.BEDROOM, false);
        ready.in(1, 3, SpaceLabel.EXTERIOR, true);
        ready.live(1, 2, 3);
        return copies;
    }

    /** {@link #service()} with the photos of the assembler given. */
    private ListingPublicQueryService service(ShownPhotosAssembler shownPhotos) {
        return new ListingPublicQueryService(listings, new DisplayConditionsAssembler(rights, units, listings), wards,
                new VisitDateAssembler(new StubVisitDatePort()), shownPhotos);
    }

    /** E05 allows with the snapshot's terms, the two photo items as given. */
    private static AdvertisingReviewFacts review(boolean interior, boolean exterior) {
        return new AdvertisingReviewFacts(UNIT, AGREEMENT, false, true, List.of(), null, interior, exterior,
                DisplayConditionsAssemblerTest.snapshotTerms(), null, null);
    }

    /**
     * The listing stored in the state given with its live revision 1 (put live at {@code NOW}), its publication row, E05
     * allowing with the snapshot's terms in effect, the unit available, a valid confirmation three days ago.
     */
    private ListingPublication world(ListingState state) {
        return world(state, RevisionFixtures.unitSnapshot());
    }

    /** {@link #world(ListingState)} with the live revision's unit snapshot given. */
    private ListingPublication world(ListingState state, UnitSnapshot snapshot) {
        ListingRevision live = ListingRevision.load("R1", 1, RevisionStatus.LIVE, "S1", CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), snapshot,
                CREATED, "S1", null, NOW, null, true);
        Listing listing = Listing.load(LISTING, CODE, UNIT, TransactionType.LONG_TERM_RENT, AGREEMENT, state, "S1",
                CREATED, CREATED, 7L, List.of(live));
        listings.put(listing);
        ListingPublication publication = ListingPublication.of(listing, live).orElseThrow();
        listings.putPublication(publication);
        rights.review(review(true, List.of(), DisplayConditionsAssemblerTest.snapshotTerms()));
        units.availability(new UnitAvailabilityFacts(UNIT, "P101", "AVAILABLE", false));
        listings.putFreshness(LISTING, new FreshnessSummary(confirmedOn, true), null);
        return publication;
    }

    private static AdvertisingReviewFacts review(boolean allowed, List<String> groups, AgreementTermsFacts.Terms terms) {
        return new AdvertisingReviewFacts(UNIT, AGREEMENT, false, allowed, groups, null, true, true, terms, null, null);
    }
}
