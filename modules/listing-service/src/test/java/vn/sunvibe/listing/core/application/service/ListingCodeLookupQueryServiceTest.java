package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.listing.core.application.query.ListingCodeLookupView;
import vn.sunvibe.listing.core.application.query.ListingListView;
import vn.sunvibe.listing.core.application.shared.external.account.StaffDirectoryPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementTermsFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitProfileFacts;
import vn.sunvibe.listing.core.application.shared.external.property.WardFacts;
import vn.sunvibe.listing.core.application.usecase.ListingListQuery;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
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
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.OneInstant;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;
import vn.sunvibe.listing.core.testsupport.StubUnitInventoryPort;
import vn.sunvibe.listing.core.testsupport.StubUnitProfilePort;
import vn.sunvibe.listing.core.testsupport.StubWardCatalogPort;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;

/**
 * The code lookup (listing-detail E07-S15b spec section 4.3, ST-2; LK-3 to LK-9) over the in-memory fakes and the real
 * display facts, at the fixed instant of the list's test through the clock seam {@code lookupAt} (E07S15b-D24): the
 * found view with its place and Sale, the misses that read nothing more than an unknown code, the scope, and the parity
 * of every case of the internal list for three callers. The rows are a copy of the fixture builder of
 * {@code ListingListQueryServiceTest}, which stays as it is.
 */
class ListingCodeLookupQueryServiceTest {

    // a copy of ListingListQueryServiceTest's constants (:63-71), plus the second Sale as a viewer
    private static final Instant NOW = Instant.parse("2026-12-18T03:00:00Z");
    private static final String SALE = "01SALE00000000000000000001";
    private static final String OTHER_SALE = "01SALE00000000000000000002";
    private static final ListingViewer SALE_VIEWER = new ListingViewer(SALE, Set.of("ROLE_SALE"));
    private static final ListingViewer OTHER_SALE_VIEWER = new ListingViewer(OTHER_SALE, Set.of("ROLE_SALE"));
    private static final ListingViewer MANAGER = new ListingViewer("01MANAGER00000000000000001",
            Set.of("ROLE_SALES_MANAGER"));
    private static final LocalDate END = LocalDate.of(2027, 3, 31);
    private static final LocalDate EARLY_END = LocalDate.of(2027, 1, 31);
    private static final ListingListQuery NONE = new ListingListQuery(null, null, null, null, null, null, null, null);
    private static final String SALE_NAME = "Nguyễn Văn An";
    private static final String UNKNOWN_CODE = "TD-ZZZZ-ZZZZ";
    private static final WardFacts PUBLICATION_WARD = new WardFacts("20194", "Hải Vân", "WARD", "48", "Đà Nẵng");

    // the cases of ST-3 of the list, one listing each; the number orders their ids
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
    private final StubUnitProfilePort profiles = new StubUnitProfilePort();
    private final StubWardCatalogPort wards = new StubWardCatalogPort();
    private final Map<String, String> names = new HashMap<>(Map.of(SALE, SALE_NAME));
    private final List<List<String>> nameCalls = new ArrayList<>();
    private final StaffDirectoryPort directory = userIds -> {
        nameCalls.add(List.copyOf(userIds));
        Map<String, String> found = new HashMap<>();
        userIds.stream().filter(names::containsKey).forEach(id -> found.put(id, names.get(id)));
        return found;
    };
    private LocalDate today = FreshnessPolicy.today(NOW);

    private ListingCodeLookupQueryService service(StubWardCatalogPort catalog) {
        return new ListingCodeLookupQueryService(listings, rights,
                new DisplayConditionsAssembler(rights, units, listings), profiles, catalog, directory);
    }

    @Test
    void lookup_foundShown_placeFromPublicationAndSale() {
        everyCase();
        wards.ward(PUBLICATION_WARD);

        Lookup lookup = lookup(codeOf(HOLDING), MANAGER);

        assertAll(
                () -> assertEquals(ListingCodeLookupView.Outcome.FOUND, lookup.view().outcome()),
                () -> assertEquals(fieldsOf(idOf(HOLDING), codeOf(HOLDING), "APARTMENT", "Hải Vân", "WARD",
                        "Đà Nẵng", ListingState.PUBLISHED, true, true, List.of(), List.of(), SALE_NAME, false),
                        fieldsOf(lookup.view().foundOrNull())),
                () -> assertTrue(lookup.repository().contains("findPublication " + codeOf(HOLDING)),
                        lookup.repository().toString()),
                () -> assertEquals(List.of(), lookup.profiles()),
                () -> assertEquals(List.of("ward 20194"), lookup.wards()));
    }

    @Test
    void lookup_neverPublished_placeFromUnitProfile() {
        everyCase();
        String unit = unitOf(LIVE_NO_ROW);
        profiles.profile(new UnitProfileFacts(unit, "HOUSE", "79", "Hồ Chí Minh", "26734", "Bến Thành", 3, 2, 80.0));
        wards.ward(new WardFacts("26734", "Bến Thành", "WARD", "79", "Hồ Chí Minh"));

        Lookup lookup = lookup(codeOf(LIVE_NO_ROW), MANAGER);

        assertAll(
                () -> assertEquals(ListingCodeLookupView.Outcome.FOUND, lookup.view().outcome()),
                () -> assertEquals(fieldsOf(idOf(LIVE_NO_ROW), codeOf(LIVE_NO_ROW), "HOUSE", "Bến Thành", "WARD",
                        "Hồ Chí Minh", ListingState.PUBLISHED, false, true, List.of(), List.of(), SALE_NAME, false),
                        fieldsOf(lookup.view().foundOrNull())),
                () -> assertTrue(lookup.repository().contains("findPublication " + codeOf(LIVE_NO_ROW)),
                        lookup.repository().toString()),
                () -> assertEquals(List.of("profile " + unit), lookup.profiles()),
                () -> assertEquals(List.of("ward 26734"), lookup.wards()));
    }

    @Test
    void lookup_archivedStoredOrEnded_listingStateNotVisible() {
        everyCase();

        for (int number : new int[]{ARCHIVED_STORED, ARCHIVED_ENDED}) {
            ListingCodeLookupView view = lookup(codeOf(number), MANAGER).view();

            assertAll("case " + number,
                    () -> assertEquals(ListingCodeLookupView.Outcome.FOUND, view.outcome()),
                    () -> assertEquals(ListingState.ARCHIVED, view.foundOrNull().state()),
                    () -> assertEquals(false, view.foundOrNull().visible()),
                    () -> assertEquals(List.of(DisplayReason.LISTING_STATE), view.foundOrNull().reasons()),
                    () -> assertEquals(List.of(), view.foundOrNull().reasonGroups()));
        }
    }

    @Test
    void lookup_unknownCode_noMatch() {
        everyCase();

        Lookup lookup = lookup(UNKNOWN_CODE, MANAGER);

        assertAll(
                () -> assertEquals(ListingCodeLookupView.Outcome.NO_MATCH, lookup.view().outcome()),
                () -> assertNull(lookup.view().foundOrNull()),
                () -> assertEquals(List.of("findListCandidateByCode " + UNKNOWN_CODE), lookup.repository()),
                () -> assertEquals(List.of(), lookup.rights()),
                () -> assertEquals(List.of(), lookup.units()),
                () -> assertEquals(List.of(), lookup.profiles()),
                () -> assertEquals(List.of(), lookup.wards()),
                () -> assertEquals(List.of(), lookup.directory()));
    }

    @Test
    void lookup_malformedOrOwnerRequest_noRead() {
        everyCase();

        Lookup malformed = lookup("TD-7K3M-Q9T", MANAGER);
        Lookup ownerRequest = lookup("SV-2222-2222", MANAGER);

        assertAll(
                () -> assertEquals(ListingCodeLookupView.noMatch(), malformed.view()),
                () -> assertEquals(ListingCodeLookupView.ownerRequestCode(), ownerRequest.view()),
                () -> assertEquals(ListingCodeLookupView.Outcome.OWNER_REQUEST_CODE, ownerRequest.view().outcome()),
                () -> assertNull(ownerRequest.view().foundOrNull()),
                () -> assertTrue(malformed.noCall(), malformed.toString()),
                () -> assertTrue(ownerRequest.noCall(), ownerRequest.toString()));
    }

    @Test
    void lookup_saleOutOfScope_sameAsUnknownNoFurtherRead() {
        everyCase();
        wards.ward(PUBLICATION_WARD);
        ListingCodeLookupView unknown = lookup(UNKNOWN_CODE, OTHER_SALE_VIEWER).view();

        Lookup lookup = lookup(codeOf(HOLDING), OTHER_SALE_VIEWER);

        assertAll(
                () -> assertEquals(unknown, lookup.view()),
                () -> assertEquals(List.of("findListCandidateByCode " + codeOf(HOLDING)), lookup.repository()),
                () -> assertEquals(List.of("standings [" + agreementOf(HOLDING) + "]"), lookup.rights()),
                () -> assertEquals(List.of(), lookup.units()),
                () -> assertEquals(List.of(), lookup.profiles()),
                () -> assertEquals(List.of(), lookup.wards()),
                () -> assertEquals(List.of(), lookup.directory()));
    }

    @Test
    void lookup_assignedSaleOrManager_nameAndViewerFlag() {
        everyCase();

        Lookup sale = lookup(codeOf(HOLDING), SALE_VIEWER);
        Lookup manager = lookup(codeOf(HOLDING), MANAGER);

        assertAll(
                () -> assertEquals(SALE_NAME, sale.view().foundOrNull().assignedSaleNameOrNull()),
                () -> assertTrue(sale.view().foundOrNull().assignedToViewer()),
                () -> assertEquals(List.of(List.of(SALE)), sale.directory()),
                () -> assertEquals(SALE_NAME, manager.view().foundOrNull().assignedSaleNameOrNull()),
                () -> assertEquals(false, manager.view().foundOrNull().assignedToViewer()),
                () -> assertEquals(List.of(List.of(SALE)), manager.directory()));
    }

    @Test
    void lookup_unknownNameOrNoStanding_nullName() {
        everyCase();
        int noStanding = CASES + 1;
        put(noStanding, spec -> spec.standing = false);
        names.clear();

        Lookup unknownName = lookup(codeOf(HOLDING), MANAGER);
        Lookup manager = lookup(codeOf(noStanding), MANAGER);
        Lookup sale = lookup(codeOf(noStanding), SALE_VIEWER);

        assertAll(
                () -> assertEquals(ListingCodeLookupView.Outcome.FOUND, unknownName.view().outcome()),
                () -> assertNull(unknownName.view().foundOrNull().assignedSaleNameOrNull()),
                () -> assertEquals(List.of(List.of(SALE)), unknownName.directory()),
                () -> assertEquals(ListingCodeLookupView.Outcome.FOUND, manager.view().outcome()),
                () -> assertNull(manager.view().foundOrNull().assignedSaleNameOrNull()),
                () -> assertEquals(false, manager.view().foundOrNull().assignedToViewer()),
                () -> assertEquals(ListingState.ARCHIVED, manager.view().foundOrNull().state()),
                () -> assertEquals(List.of(), manager.directory()),
                () -> assertEquals(ListingCodeLookupView.noMatch(), sale.view()));
    }

    @Test
    void lookup_wardMissingOrOtherProvince_nullWardFields() {
        everyCase();
        StubWardCatalogPort without = new StubWardCatalogPort();
        StubWardCatalogPort otherProvince = new StubWardCatalogPort()
                .ward(new WardFacts("20194", "Hải Vân", "WARD", "79", "Hồ Chí Minh"));

        for (StubWardCatalogPort catalog : List.of(without, otherProvince)) {
            ListingCodeLookupView view = lookup(catalog, codeOf(HOLDING), MANAGER).view();

            assertAll(
                    () -> assertEquals(ListingCodeLookupView.Outcome.FOUND, view.outcome()),
                    () -> assertEquals("APARTMENT", view.foundOrNull().propertyTypeOrNull()),
                    () -> assertNull(view.foundOrNull().wardNameOrNull()),
                    () -> assertNull(view.foundOrNull().wardTypeOrNull()),
                    () -> assertNull(view.foundOrNull().provinceNameOrNull()),
                    () -> assertEquals(List.of("ward 20194"), catalog.calls()));
        }
    }

    @Test
    void lookup_everyCaseThreeViewers_parityWithList() {
        everyCase();
        ListingListQueryService list = new ListingListQueryService(listings, rights,
                new DisplayConditionsAssembler(rights, units, listings));

        for (ListingViewer viewer : List.of(MANAGER, SALE_VIEWER, OTHER_SALE_VIEWER)) {
            List<ListingListView.Item> answer = list.listingsAt(NONE, viewer, NOW).items();
            for (int number = 1; number <= CASES; number++) {
                String id = idOf(number);
                ListingListView.Item item = answer.stream().filter(each -> each.listingId().equals(id)).findFirst()
                        .orElse(null);
                ListingCodeLookupView view = service(wards).lookupAt(codeOf(number), viewer, NOW);
                String where = viewer.userId() + " case " + number;
                if (item == null) {
                    assertEquals(ListingCodeLookupView.noMatch(), view, where);
                } else {
                    ListingCodeLookupView.Found found = view.foundOrNull();
                    assertAll(where,
                            () -> assertEquals(ListingCodeLookupView.Outcome.FOUND, view.outcome()),
                            () -> assertEquals(item.state(), found.state()),
                            () -> assertEquals(item.visible(), found.visible()),
                            () -> assertEquals(item.conditionsRead(), found.conditionsRead()),
                            () -> assertEquals(item.reasons(), found.reasons()),
                            () -> assertEquals(item.reasonGroups(), found.reasonGroups()));
                }
            }
            if (viewer.equals(OTHER_SALE_VIEWER)) {
                assertEquals(List.of(), answer, "no row is in the second Sale's scope");
            }
        }
    }

    @Test
    void lookup_transaction_repeatableReadReadOnly() throws NoSuchMethodException {
        Transactional transactional = ListingCodeLookupQueryService.class
                .getMethod("lookup", String.class, ListingViewer.class)
                .getAnnotation(Transactional.class);

        assertAll(
                () -> assertTrue(transactional.readOnly()),
                () -> assertEquals(Isolation.REPEATABLE_READ, transactional.isolation()));
    }

    /**
     * brokerage-agreement E05-S12 spec S12-D10: the standing and the display facts of one lookup are asked at one
     * instant: the one given, or the start of the request.
     */
    @Test
    void rightsPort_oneRequest_oneInstant() {
        everyCase();

        assertAll(
                () -> OneInstant.assertGiven("lookupAt", rights, NOW,
                        () -> service(wards).lookupAt(codeOf(HOLDING), MANAGER, NOW)),
                () -> OneInstant.assertOwn("lookup", rights, () -> service(wards).lookup(codeOf(HOLDING), MANAGER)));
        assertEquals(2 + 2, rights.calls().size());
    }

    // ---- the calls of one lookup

    /** A lookup's view and what each fake, stub and the directory recorded during it, in order. */
    private record Lookup(ListingCodeLookupView view, List<String> repository, List<String> rights,
                          List<String> units, List<String> profiles, List<String> wards,
                          List<List<String>> directory) {

        boolean noCall() {
            return repository.isEmpty() && rights.isEmpty() && units.isEmpty() && profiles.isEmpty()
                    && wards.isEmpty() && directory.isEmpty();
        }
    }

    private Lookup lookup(String text, ListingViewer viewer) {
        return lookup(wards, text, viewer);
    }

    /** {@code lookupAt} at the fixed instant, with the sizes of every record taken just before the call. */
    private Lookup lookup(StubWardCatalogPort catalog, String text, ListingViewer viewer) {
        int repository = listings.calls().size();
        int right = rights.calls().size();
        int unit = units.calls().size();
        int profile = profiles.calls().size();
        int ward = catalog.calls().size();
        int name = nameCalls.size();
        ListingCodeLookupView view = service(catalog).lookupAt(text, viewer, NOW);
        return new Lookup(view, after(listings.calls(), repository), after(rights.calls(), right),
                after(units.calls(), unit), after(profiles.calls(), profile), after(catalog.calls(), ward),
                after(List.copyOf(nameCalls), name));
    }

    private static <T> List<T> after(List<T> calls, int size) {
        return List.copyOf(calls.subList(size, calls.size()));
    }

    /** The found part's fields in order, so a failure prints them ({@code Found.toString()} hides them). */
    private static List<Object> fieldsOf(ListingCodeLookupView.Found found) {
        if (found == null) {
            return null;
        }
        return fieldsOf(found.listingId(), found.code(), found.propertyTypeOrNull(), found.wardNameOrNull(),
                found.wardTypeOrNull(), found.provinceNameOrNull(), found.state(), found.visible(),
                found.conditionsRead(), found.reasons(), found.reasonGroups(), found.assignedSaleNameOrNull(),
                found.assignedToViewer());
    }

    private static List<Object> fieldsOf(Object... fields) {
        return Arrays.asList(fields);
    }

    // ---- fixtures: a copy of ListingListQueryServiceTest's builder (:376-488, :512-514), E07S15b-D24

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

    private static String idOf(int number) {
        return "01L" + "%023d".formatted(number);
    }

    /** The code {@link #put} gives the case's listing. */
    private static String codeOf(int number) {
        return ListingCode.draw(new Random(number)).value();
    }

    /** The unit {@link #put} gives a case without its own unit. */
    private static String unitOf(int number) {
        return "01U" + "%023d".formatted(number);
    }

    private static String agreementOf(int number) {
        return "01A" + "%023d".formatted(number);
    }
}
