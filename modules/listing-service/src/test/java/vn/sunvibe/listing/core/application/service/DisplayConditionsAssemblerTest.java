package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingAnswerFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementTermsFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitAgreementPair;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitDisplayFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.domain.model.listing.AgreementReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.DisplayConditions;
import vn.sunvibe.listing.core.domain.model.listing.DisplayReason;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.ListingConditions;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.domain.model.listing.UnitAvailability;
import vn.sunvibe.listing.core.domain.model.photo.PhotoDisplayScope;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.domain.policy.listing.ListingDisplayPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.OneInstant;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;
import vn.sunvibe.listing.core.testsupport.StubUnitInventoryPort;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CODE;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.NOW;

/**
 * Where the display facts come from (listing-publish E06-S6 spec E06S6-D4, D8 lock order; PL-11, PL-18 halves): for a
 * command, E05's answer under its share lock first, then E05's terms, then property's availability, then the freshness
 * summary; for a read, E05's review answer without a lock. E05's groups are mapped by code and an unknown one fails, as
 * an availability property sends that listing does not know; a unit property does not know is not available.
 * Pinned before listing-publish E06-S7c (spec section 8.1), which keeps these ten tests as they are and adds the tests
 * of the set form {@code withoutLock(List, Map, Instant)} (E06S7c-D3, LJ-18).
 */
class DisplayConditionsAssemblerTest {

    private static final String LISTING = "01LISTING00000000000000001";
    private static final String AGREEMENT = "01AGREEMENT000000000000001";
    private static final String UNIT = "01UNIT00000000000000000001";
    private static final ListingRow ROW = new ListingRow(LISTING, CODE, UNIT, TransactionType.LONG_TERM_RENT, AGREEMENT,
            ListingState.UNPUBLISHED, "S1", CREATED, 7L);

    private final List<String> log = new ArrayList<>();
    private final InMemoryListingRepository listings = new InMemoryListingRepository() {
        @Override
        public FreshnessSummary findFreshnessSummary(String listingId) {
            log.add("findFreshnessSummary");
            return super.findFreshnessSummary(listingId);
        }
    };
    private final StubAdvertisingRightPort rights = new StubAdvertisingRightPort() {
        @Override
        public Optional<AdvertisingAnswerFacts> answerUnderShareLock(String unitId, String agreementId, Instant now) {
            log.add("answerUnderShareLock");
            return super.answerUnderShareLock(unitId, agreementId, now);
        }

        @Override
        public Optional<AgreementTermsFacts> terms(String unitId, String agreementId, Instant now) {
            log.add("terms");
            return super.terms(unitId, agreementId, now);
        }

        @Override
        public Optional<AdvertisingReviewFacts> review(String unitId, String agreementId, Instant now) {
            log.add("review");
            return super.review(unitId, agreementId, now);
        }

        @Override
        public UnitDisplayFacts displayFacts(Collection<UnitAgreementPair> pairs, Instant now) {
            log.add("displayFacts");
            return super.displayFacts(pairs, now);
        }
    };
    private final StubUnitInventoryPort units = new StubUnitInventoryPort() {
        @Override
        public List<UnitAvailabilityFacts> availability(Collection<String> unitIds) {
            log.add("availability");
            return super.availability(unitIds);
        }
    };

    DisplayConditionsAssemblerTest() {
        rights.unitsFrom(units);
    }

    private DisplayConditionsAssembler assembler() {
        return new DisplayConditionsAssembler(rights, units, listings);
    }

    @Test
    void underShareLock_readsShareLockThenTermsThenUnitThenFreshness() {
        holdingWorld();

        DisplayConditions conditions = assembler().underShareLock(ROW, ListingState.UNPUBLISHED, NOW);

        assertEquals(List.of("answerUnderShareLock", "terms", "availability", "findFreshnessSummary"), log);
        assertAll(
                () -> assertEquals(ListingState.UNPUBLISHED, conditions.state()),
                () -> assertFalse(conditions.agreementEnded()),
                () -> assertTrue(conditions.advertisingAllowed()),
                () -> assertEquals(List.of(), conditions.agreementGroups()),
                () -> assertEquals(UnitAvailability.AVAILABLE, conditions.unitAvailabilityOrNull()),
                () -> assertFalse(conditions.availabilityDiffers()),
                () -> assertEquals(confirmedToday(), conditions.freshness()),
                () -> assertEquals(List.of(), ListingDisplayPolicy.putLiveReasons(conditions,
                        RevisionFixtures.inEffectTerms(), NOW)));
    }

    @Test
    void fromOneRead_oneListing_readsBothHalvesOnceNoShareLock() {
        holdingWorld();
        rights.review(new AdvertisingReviewFacts(UNIT, AGREEMENT, false, false, List.of("SUSPENDED", "OWNER"), null,
                true, true, snapshotTerms(), null, null));

        DisplayConditions conditions = assembler().fromOneRead(ROW, ListingState.PUBLISHED, NOW);

        assertEquals(List.of("displayFacts", "findFreshnessSummary"), log);
        assertAll(
                () -> assertEquals(ListingState.PUBLISHED, conditions.state()),
                () -> assertFalse(conditions.advertisingAllowed()),
                () -> assertEquals(List.of(AgreementReasonGroup.SUSPENDED, AgreementReasonGroup.OWNER),
                        conditions.agreementGroups()),
                () -> assertEquals(List.of(DisplayReason.ADVERTISING_RIGHT), ListingDisplayPolicy.putLiveReasons(
                        conditions, RevisionFixtures.inEffectTerms(), NOW)));
    }

    @Test
    void underShareLock_givenSummary_readsNoSummary() {
        holdingWorld();
        FreshnessSummary next = new FreshnessSummary(FreshnessPolicy.today(NOW).minusDays(1), true);

        DisplayConditions conditions = assembler().underShareLock(ROW, ListingState.UNPUBLISHED, next, NOW);

        assertEquals(List.of("answerUnderShareLock", "terms", "availability"), log);
        assertEquals(next, conditions.freshness());
    }

    @Test
    void underShareLock_noE05Answer_noAgreementGroup() {
        units.availability(new UnitAvailabilityFacts(UNIT, "P101", "AVAILABLE", false));

        DisplayConditions conditions = assembler().underShareLock(ROW, ListingState.UNPUBLISHED, NOW);

        assertAll(
                () -> assertFalse(conditions.agreementEnded()),
                () -> assertFalse(conditions.advertisingAllowed()),
                () -> assertEquals(List.of(AgreementReasonGroup.NO_AGREEMENT), conditions.agreementGroups()),
                () -> assertNull(conditions.termsInEffectOrNull()),
                () -> assertTrue(ListingDisplayPolicy.putLiveReasons(conditions, RevisionFixtures.inEffectTerms(), NOW)
                        .contains(DisplayReason.ADVERTISING_RIGHT)));
    }

    @Test
    void underShareLock_unknownE05Group_illegalState() {
        holdingWorld();
        rights.answer(new AdvertisingAnswerFacts(UNIT, AGREEMENT, false, false, List.of("SOMETHING_NEW")));

        assertThrows(IllegalStateException.class,
                () -> assembler().underShareLock(ROW, ListingState.UNPUBLISHED, NOW));
    }

    @Test
    void underShareLock_unitWithoutAvailability_illegalState() {
        holdingWorld();
        units.availability(new UnitAvailabilityFacts(UNIT, "P101", null, false));

        assertThrows(IllegalStateException.class,
                () -> assembler().underShareLock(ROW, ListingState.UNPUBLISHED, NOW));
    }

    @Test
    void underShareLock_unknownAvailability_illegalState() {
        holdingWorld();
        units.availability(new UnitAvailabilityFacts(UNIT, "P101", "RESERVED", false));

        assertThrows(IllegalStateException.class,
                () -> assembler().underShareLock(ROW, ListingState.UNPUBLISHED, NOW));
    }

    @Test
    void underShareLock_unitUnknownToProperty_unitNotAvailable() {
        rights.answer(new AdvertisingAnswerFacts(UNIT, AGREEMENT, false, true, List.of()));
        rights.terms(UNIT, AGREEMENT, new AgreementTermsFacts(false, snapshotTerms(), null, null));
        listings.putFreshness(LISTING, confirmedToday(), null);

        DisplayConditions conditions = assembler().underShareLock(ROW, ListingState.UNPUBLISHED, NOW);

        assertNull(conditions.unitAvailabilityOrNull());
        assertEquals(List.of(DisplayReason.UNIT_NOT_AVAILABLE), ListingDisplayPolicy.putLiveReasons(conditions,
                RevisionFixtures.inEffectTerms(), NOW));
    }

    @Test
    void fromOneRead_oneListingUnknownE05Group_illegalState() {
        holdingWorld();
        rights.review(new AdvertisingReviewFacts(UNIT, AGREEMENT, false, false, List.of("SOMETHING_NEW"), null, true,
                true, snapshotTerms(), null, null));

        assertThrows(IllegalStateException.class, () -> assembler().fromOneRead(ROW, ListingState.UNPUBLISHED, NOW));
    }

    @Test
    void fromOneRead_oneListingUnknownAvailability_illegalState() {
        holdingWorld();
        rights.review(new AdvertisingReviewFacts(UNIT, AGREEMENT, false, true, List.of(), null, true, true,
                snapshotTerms(), null, null));
        units.availability(new UnitAvailabilityFacts(UNIT, "P101", "RESERVED", false));

        assertThrows(IllegalStateException.class, () -> assembler().fromOneRead(ROW, ListingState.UNPUBLISHED, NOW));
    }

    /**
     * listing-publish E06-S7c spec E06S7c-D3, LJ-18: three listings of three units and agreements: one {@code reviews}
     * call with the three pairs and one {@code availability} call with the three units, and each entry equal to what the
     * single read form answers for its row with its stored state.
     */
    @Test
    void withoutLock_setOfThree_oneCallEachEqualToSingle() {
        List<ListingRow> rows = List.of(
                row("01LISTING0000000000000000S1", "01UNIT000000000000000000S1", "01AGREEMENT00000000000000S1",
                        ListingState.PUBLISHED),
                row("01LISTING0000000000000000S2", "01UNIT000000000000000000S2", "01AGREEMENT00000000000000S2",
                        ListingState.UNPUBLISHED),
                row("01LISTING0000000000000000S3", "01UNIT000000000000000000S3", "01AGREEMENT00000000000000S3",
                        ListingState.PAUSED));
        reviewOf(rows.get(0), false, true, List.of(), snapshotTerms());
        reviewOf(rows.get(1), false, false, List.of("SUSPENDED", "OWNER"), snapshotTerms());
        reviewOf(rows.get(2), true, false, List.of("ENDED"), null);
        units.availability(new UnitAvailabilityFacts(rows.get(0).unitId(), "P101", "AVAILABLE", false));
        units.availability(new UnitAvailabilityFacts(rows.get(1).unitId(), "P102", "OCCUPIED", false));
        units.availability(new UnitAvailabilityFacts(rows.get(2).unitId(), "P103", "AVAILABLE", true));
        Map<String, FreshnessSummary> freshness = freshnessOf(rows, List.of(confirmedToday(), FreshnessSummary.none(),
                new FreshnessSummary(FreshnessPolicy.today(NOW).minusDays(3), false)));

        List<ListingConditions> entries = assembler().withoutLock(rows, freshness, NOW);
        List<String> reviewCalls = rights.calls();
        List<String> unitCalls = units.calls();

        List<ListingConditions> single = singleForms(rows);
        assertAll(
                () -> assertEquals(List.of("reviews [01UNIT000000000000000000S1 01AGREEMENT00000000000000S1,"
                        + " 01UNIT000000000000000000S2 01AGREEMENT00000000000000S2,"
                        + " 01UNIT000000000000000000S3 01AGREEMENT00000000000000S3]"), reviewCalls),
                () -> assertEquals(List.of("availability [01UNIT000000000000000000S1, 01UNIT000000000000000000S2,"
                        + " 01UNIT000000000000000000S3]"), unitCalls),
                () -> assertEquals(single, entries),
                () -> assertEquals(conditionsOf(single), conditionsOf(entries)));
    }

    /**
     * E06S7c-D3: two rows of one (unit, agreement) pair and a third on that unit under another agreement: the pair and
     * the unit sent once each, and every row answered with its own pair's and unit's answer, in the rows' order.
     */
    @Test
    void withoutLock_repeatedPairAndUnit_oneEntryEachEveryRowAnswered() {
        String unit = "01UNIT000000000000000000R1";
        List<ListingRow> rows = List.of(
                row("01LISTING0000000000000000R1", unit, "01AGREEMENT00000000000000R1", ListingState.PUBLISHED),
                row("01LISTING0000000000000000R2", unit, "01AGREEMENT00000000000000R1", ListingState.PUBLISHED),
                row("01LISTING0000000000000000R3", unit, "01AGREEMENT00000000000000R2", ListingState.PUBLISHED));
        reviewOf(rows.get(0), false, true, List.of(), snapshotTerms());
        reviewOf(rows.get(2), false, false, List.of("OWNER"), snapshotTerms());
        units.availability(new UnitAvailabilityFacts(unit, "P101", "AVAILABLE", false));
        Map<String, FreshnessSummary> freshness = freshnessOf(rows, List.of(confirmedToday(), confirmedToday(),
                confirmedToday()));

        List<ListingConditions> entries = assembler().withoutLock(rows, freshness, NOW);
        List<String> reviewCalls = rights.calls();
        List<String> unitCalls = units.calls();

        List<ListingConditions> single = singleForms(rows);
        assertAll(
                () -> assertEquals(List.of("reviews [" + unit + " 01AGREEMENT00000000000000R1, " + unit
                        + " 01AGREEMENT00000000000000R2]"), reviewCalls),
                () -> assertEquals(List.of("availability [" + unit + "]"), unitCalls),
                () -> assertEquals(single, entries),
                () -> assertEquals(conditionsOf(single), conditionsOf(entries)));
    }

    /** E06S7c-D3, E06S1-D9: an E05 group listing does not know empties only the entries of that pair (not visible). */
    @Test
    void withoutLock_unknownGroup_onlyThatPairEmpty() {
        List<ListingRow> rows = List.of(
                row("01LISTING0000000000000000U1", "01UNIT000000000000000000U1", "01AGREEMENT00000000000000U1",
                        ListingState.PUBLISHED),
                row("01LISTING0000000000000000U2", "01UNIT000000000000000000U1", "01AGREEMENT00000000000000U1",
                        ListingState.PUBLISHED),
                row("01LISTING0000000000000000U3", "01UNIT000000000000000000U2", "01AGREEMENT00000000000000U2",
                        ListingState.PUBLISHED));
        reviewOf(rows.get(0), false, false, List.of("SOMETHING_NEW"), snapshotTerms());
        reviewOf(rows.get(2), false, true, List.of(), snapshotTerms());
        units.availability(new UnitAvailabilityFacts("01UNIT000000000000000000U1", "P101", "AVAILABLE", false));
        units.availability(new UnitAvailabilityFacts("01UNIT000000000000000000U2", "P102", "AVAILABLE", false));

        List<ListingConditions> entries = assembler().withoutLock(rows, freshnessOf(rows, List.of(confirmedToday(),
                confirmedToday(), confirmedToday())), NOW);

        assertEquals(List.of(false, false, true), entries.stream().map(ListingConditions::readable).toList());
    }

    /**
     * E06S7c-D3, SV-340 (5): an availability listing does not know, and terms with a code it does not know, each empty only the
     * entry of their own row.
     */
    @Test
    void withoutLock_unknownAvailabilityOrTermsCode_onlyThatRowEmpty() {
        List<ListingRow> rows = List.of(
                row("01LISTING0000000000000000W1", "01UNIT000000000000000000W1", "01AGREEMENT00000000000000W1",
                        ListingState.PUBLISHED),
                row("01LISTING0000000000000000W2", "01UNIT000000000000000000W2", "01AGREEMENT00000000000000W2",
                        ListingState.PUBLISHED),
                row("01LISTING0000000000000000W3", "01UNIT000000000000000000W3", "01AGREEMENT00000000000000W3",
                        ListingState.PUBLISHED));
        AgreementTermsFacts.Terms known = snapshotTerms();
        reviewOf(rows.get(0), false, true, List.of(), known);
        reviewOf(rows.get(1), false, true, List.of(), new AgreementTermsFacts.Terms(known.monthlyRentOrNull(),
                "HANDSHAKE", known.depositMonthsOrNull(), known.depositAmountOrNull(), known.minimumTermMonthsOrNull(),
                known.paymentPeriodMonthsOrNull(), known.fees()));
        reviewOf(rows.get(2), false, true, List.of(), known);
        units.availability(new UnitAvailabilityFacts(rows.get(0).unitId(), "P101", "SOMETHING_NEW", false));
        units.availability(new UnitAvailabilityFacts(rows.get(1).unitId(), "P102", "AVAILABLE", false));
        units.availability(new UnitAvailabilityFacts(rows.get(2).unitId(), "P103", "AVAILABLE", false));

        List<ListingConditions> entries = assembler().withoutLock(rows, freshnessOf(rows, List.of(confirmedToday(),
                confirmedToday(), confirmedToday())), NOW);

        assertEquals(List.of(false, false, true), entries.stream().map(ListingConditions::readable).toList());
    }

    /** E06S7c-D3: more than 250 rows are refused before any read. */
    @Test
    void withoutLock_251Rows_refused() {
        List<ListingRow> rows = new ArrayList<>();
        Map<String, FreshnessSummary> freshness = new HashMap<>();
        for (int n = 0; n < 251; n++) {
            ListingRow row = row(String.format("01LISTING%017d", n), UNIT, AGREEMENT, ListingState.PUBLISHED);
            rows.add(row);
            freshness.put(row.listingId(), confirmedToday());
        }

        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> assembler().withoutLock(rows, freshness, NOW)),
                () -> assertEquals(List.of(List.of(), List.of()), List.of(rights.calls(), units.calls()),
                        "neither stub recorded a call"));
    }

    /** Plan E06S7c-P2: a row whose listing has no freshness summary in the map is a caller error, before any read. */
    @Test
    void withoutLock_rowWithoutFreshness_refused() {
        ListingRow first = row("01LISTING0000000000000000F1", UNIT, AGREEMENT, ListingState.PUBLISHED);
        ListingRow second = row("01LISTING0000000000000000F2", UNIT, AGREEMENT, ListingState.PUBLISHED);

        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> assembler().withoutLock(List.of(first, second),
                        Map.of(first.listingId(), confirmedToday()), NOW)),
                () -> assertEquals(List.of(List.of(), List.of()), List.of(rights.calls(), units.calls()),
                        "neither stub recorded a call"));
    }

    /** No row: an empty answer and no read. */
    @Test
    void withoutLock_noRows_emptyNoRead() {
        List<ListingConditions> entries = assembler().withoutLock(List.of(), Map.of(), NOW);

        assertAll(
                () -> assertEquals(List.of(), entries, "the answer"),
                () -> assertEquals(List.of(List.of(), List.of()), List.of(rights.calls(), units.calls()),
                        "neither stub recorded a call"));
    }

    /** Plan E06S7c-P2: E05 answering one pair twice is a broken port: the whole set fails. */
    @Test
    void withoutLock_pairAnsweredTwice_illegalState() {
        AdvertisingReviewFacts review = new AdvertisingReviewFacts(UNIT, AGREEMENT, false, true, List.of(), null, true,
                true, snapshotTerms(), null, null);
        StubAdvertisingRightPort twice = new StubAdvertisingRightPort() {
            @Override
            public List<AdvertisingReviewFacts> reviews(Collection<UnitAgreementPair> pairs, Instant now) {
                return List.of(review, review);
            }
        };
        units.availability(new UnitAvailabilityFacts(UNIT, "P101", "AVAILABLE", false));
        ListingRow row = row(LISTING, UNIT, AGREEMENT, ListingState.PUBLISHED);

        assertThrows(IllegalStateException.class, () -> new DisplayConditionsAssembler(twice, units, listings)
                .withoutLock(List.of(row), Map.of(LISTING, confirmedToday()), NOW));
    }

    /** Plan E06S7c-P2: property answering one unit twice is a broken port: the whole set fails. */
    @Test
    void withoutLock_unitAnsweredTwice_illegalState() {
        UnitAvailabilityFacts facts = new UnitAvailabilityFacts(UNIT, "P101", "AVAILABLE", false);
        StubUnitInventoryPort twice = new StubUnitInventoryPort() {
            @Override
            public List<UnitAvailabilityFacts> availability(Collection<String> unitIds) {
                return List.of(facts, facts);
            }
        };
        rights.review(new AdvertisingReviewFacts(UNIT, AGREEMENT, false, true, List.of(), null, true, true,
                snapshotTerms(), null, null));
        ListingRow row = row(LISTING, UNIT, AGREEMENT, ListingState.PUBLISHED);

        assertThrows(IllegalStateException.class, () -> new DisplayConditionsAssembler(rights, twice, listings)
                .withoutLock(List.of(row), Map.of(LISTING, confirmedToday()), NOW));
    }

    // ==================== listing-detail E07-S3: the unit's usable survey sources (E07S3-D5) ====================

    /** E07S3-D5: each entry carries its own unit's usable sources; an entry left without facts carries none. */
    @Test
    void withoutLock_setOfRows_usableIdsCopiedPerEntry() {
        List<ListingRow> rows = List.of(
                row("01LISTING0000000000000000V1", "01UNIT000000000000000000V1", "01AGREEMENT00000000000000V1",
                        ListingState.PUBLISHED),
                row("01LISTING0000000000000000V2", "01UNIT000000000000000000V2", "01AGREEMENT00000000000000V2",
                        ListingState.PUBLISHED),
                row("01LISTING0000000000000000V3", "01UNIT000000000000000000V3", "01AGREEMENT00000000000000V3",
                        ListingState.PUBLISHED));
        reviewOf(rows.get(0), false, true, List.of(), snapshotTerms());
        reviewOf(rows.get(1), false, false, List.of("SOMETHING_NEW"), snapshotTerms());
        reviewOf(rows.get(2), false, true, List.of(), snapshotTerms());
        units.availability(new UnitAvailabilityFacts(rows.get(0).unitId(), "P101", "AVAILABLE", false,
                List.of("01REV1", "01REV2")));
        units.availability(new UnitAvailabilityFacts(rows.get(1).unitId(), "P102", "AVAILABLE", false,
                List.of("01REV3")));
        Map<String, FreshnessSummary> freshness = freshnessOf(rows, List.of(confirmedToday(), confirmedToday(),
                confirmedToday()));

        List<ListingConditions> entries = assembler().withoutLock(rows, freshness, NOW);

        assertAll(
                () -> assertEquals(List.of("01REV1", "01REV2"), entries.get(0).usableSourceIds(), "its unit's ids"),
                () -> assertFalse(entries.get(1).readable(), "an unknown group empties the entry"),
                () -> assertEquals(List.of(), entries.get(1).usableSourceIds(), "an unreadable entry has none"),
                () -> assertTrue(entries.get(2).readable()),
                () -> assertEquals(List.of(), entries.get(2).usableSourceIds(), "a unit property does not know has none"));
    }

    /**
     * SV-362: the entries of the two reads from one. Four rows, two of them on one unit: E05 allows, stopped, unknown to
     * listing (an empty entry), and a unit nobody answers. One call with each distinct pair, no call of property's port,
     * and entry by entry what the two reads answer, the usable sources included.
     */
    @Test
    void fromOneRead_setOfRows_oneCallEntriesOfTheTwoReads() {
        List<ListingRow> rows = List.of(
                row("01LISTING0000000000000000D1", "01UNIT000000000000000000D1", "01AGREEMENT00000000000000D1",
                        ListingState.PUBLISHED),
                row("01LISTING0000000000000000D2", "01UNIT000000000000000000D1", "01AGREEMENT00000000000000D2",
                        ListingState.PAUSED),
                row("01LISTING0000000000000000D3", "01UNIT000000000000000000D3", "01AGREEMENT00000000000000D3",
                        ListingState.PUBLISHED),
                row("01LISTING0000000000000000D4", "01UNIT000000000000000000D4", "01AGREEMENT00000000000000D4",
                        ListingState.PUBLISHED));
        reviewOf(rows.get(0), false, true, List.of(), snapshotTerms());
        reviewOf(rows.get(1), false, false, List.of("SUSPENDED", "OWNER"), snapshotTerms());
        reviewOf(rows.get(2), false, false, List.of("SOMETHING_NEW"), snapshotTerms());
        units.availability(new UnitAvailabilityFacts("01UNIT000000000000000000D1", "P101", "OCCUPIED", true,
                List.of("01REV1")));
        units.availability(new UnitAvailabilityFacts("01UNIT000000000000000000D3", "P103", "AVAILABLE", false));
        Map<String, FreshnessSummary> freshness = freshnessOf(rows, List.of(confirmedToday(), FreshnessSummary.none(),
                confirmedToday(), confirmedToday()));

        List<ListingConditions> entries = assembler().fromOneRead(rows, freshness, NOW);
        List<String> rightCalls = rights.calls();
        List<String> unitCalls = units.calls();

        List<ListingConditions> twoReads = assembler().withoutLock(rows, freshness, NOW);
        assertAll(
                () -> assertEquals(List.of("displayFacts [01UNIT000000000000000000D1 01AGREEMENT00000000000000D1,"
                        + " 01UNIT000000000000000000D1 01AGREEMENT00000000000000D2,"
                        + " 01UNIT000000000000000000D3 01AGREEMENT00000000000000D3,"
                        + " 01UNIT000000000000000000D4 01AGREEMENT00000000000000D4]"), rightCalls),
                () -> assertEquals(List.of(), unitCalls, "property's own port"),
                () -> assertEquals(List.of(true, true, false, true),
                        entries.stream().map(ListingConditions::readable).toList()),
                () -> assertEquals(List.of("01REV1"), entries.getFirst().usableSourceIds()),
                () -> assertEquals(twoReads, entries),
                () -> assertEquals(conditionsOf(twoReads), conditionsOf(entries)));
    }

    /** SV-362: the bounds of the set read hold for the one read too: 251 rows refused, no row, neither with a read. */
    @Test
    void fromOneRead_tooManyOrNoRows_noRead() {
        List<ListingRow> rows = new ArrayList<>();
        Map<String, FreshnessSummary> freshness = new HashMap<>();
        for (int n = 0; n < 251; n++) {
            ListingRow row = row(String.format("01LISTING%017d", n), UNIT, AGREEMENT, ListingState.PUBLISHED);
            rows.add(row);
            freshness.put(row.listingId(), confirmedToday());
        }

        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> assembler().fromOneRead(rows, freshness, NOW)),
                () -> assertEquals(List.of(), assembler().fromOneRead(List.of(), Map.of(), NOW)),
                () -> assertEquals(List.of(), log, "no read"));
    }

    /** E07S3-D5: the facts {@code fromOneRead} answers for the row, with the unit's usable sources beside them. */
    @Test
    void withoutLockAndSources_sameFactsAsFromOneRead_plusUsableIds() {
        holdingWorld();
        allowedReview();
        units.availability(new UnitAvailabilityFacts(UNIT, "P101", "AVAILABLE", false, List.of("01REV1", "01REV2")));

        ListingConditions entry = assembler().withoutLockAndSources(ROW, ListingState.PUBLISHED, NOW);

        assertEquals(new ListingConditions(LISTING, assembler().fromOneRead(ROW, ListingState.PUBLISHED, NOW),
                List.of("01REV1", "01REV2"), null, new PhotoDisplayScope(true, true)), entry);
    }

    // ==================== listing-publish E06-S14: the photos the agreement lets the public see (spec 5.6) ============

    /** E05's two photo items, each as the review answers it, in the entry of each row; no second question to E05. */
    @Test
    void withoutLock_reviewFlags_scopeOfTheAnswer() {
        List<ListingRow> rows = List.of(
                row("01LISTING0000000000000000P1", "01UNIT000000000000000000P1", "01AGREEMENT00000000000000P1",
                        ListingState.PUBLISHED),
                row("01LISTING0000000000000000P2", "01UNIT000000000000000000P2", "01AGREEMENT00000000000000P2",
                        ListingState.PUBLISHED),
                row("01LISTING0000000000000000P3", "01UNIT000000000000000000P3", "01AGREEMENT00000000000000P3",
                        ListingState.PUBLISHED));
        photosOf(rows.get(0), true, false);
        photosOf(rows.get(1), false, true);
        photosOf(rows.get(2), false, false);
        Map<String, FreshnessSummary> freshness = freshnessOf(rows, List.of(confirmedToday(), confirmedToday(),
                confirmedToday()));

        List<ListingConditions> entries = assembler().withoutLock(rows, freshness, NOW);

        assertEquals(List.of(new PhotoDisplayScope(true, false), new PhotoDisplayScope(false, true),
                PhotoDisplayScope.NONE), entries.stream().map(ListingConditions::photos).toList());
        assertEquals(1, rights.calls().size(), rights.calls().toString());
    }

    @Test
    void withoutLockAndSources_reviewFlags_scopeOfTheAnswer() {
        holdingWorld();
        for (PhotoDisplayScope scope : List.of(new PhotoDisplayScope(true, false), new PhotoDisplayScope(false, true),
                PhotoDisplayScope.NONE)) {
            photosOf(ROW, scope.interior(), scope.exterior());

            assertEquals(scope, assembler().withoutLockAndSources(ROW, ListingState.PUBLISHED, NOW).photos());
        }
    }

    /** Fail closed: an entry without facts and a pair E05 does not answer let nobody see a photo. */
    @Test
    void unreadableOrNoAnswer_scopeNone() {
        List<ListingRow> rows = List.of(
                row("01LISTING0000000000000000Q1", "01UNIT000000000000000000Q1", "01AGREEMENT00000000000000Q1",
                        ListingState.PUBLISHED),
                row("01LISTING0000000000000000Q2", "01UNIT000000000000000000Q2", "01AGREEMENT00000000000000Q2",
                        ListingState.PUBLISHED));
        reviewOf(rows.get(0), false, false, List.of("SOMETHING_NEW"), snapshotTerms());
        Map<String, FreshnessSummary> freshness = freshnessOf(rows, List.of(confirmedToday(), confirmedToday()));

        List<ListingConditions> entries = assembler().withoutLock(rows, freshness, NOW);

        assertAll(
                () -> assertEquals(List.of(false, true), entries.stream().map(ListingConditions::readable).toList()),
                () -> assertEquals(List.of(PhotoDisplayScope.NONE, PhotoDisplayScope.NONE),
                        entries.stream().map(ListingConditions::photos).toList()),
                () -> assertEquals(PhotoDisplayScope.NONE,
                        assembler().withoutLockAndSources(ROW, ListingState.PUBLISHED, NOW).photos()));
    }

    /**
     * SV-362, E07S3-D5: E05's answer and the unit from one read, then the freshness summary: property is not asked for the
     * unit a second time, neither for its availability nor for its sources.
     */
    @Test
    void withoutLockAndSources_readsBothHalvesOnceThenFreshness() {
        holdingWorld();
        allowedReview();

        assembler().withoutLockAndSources(ROW, ListingState.PUBLISHED, NOW);

        assertEquals(List.of("displayFacts", "findFreshnessSummary"), log);
        assertEquals(List.of("displayFacts [" + UNIT + " " + AGREEMENT + "]"), rights.calls());
        assertEquals(List.of(), units.calls());
    }

    @Test
    void withoutLockAndSources_unknownE05Group_illegalState() {
        holdingWorld();
        rights.review(new AdvertisingReviewFacts(UNIT, AGREEMENT, false, false, List.of("SOMETHING_NEW"), null, true,
                true, snapshotTerms(), null, null));

        assertThrows(IllegalStateException.class,
                () -> assembler().withoutLockAndSources(ROW, ListingState.UNPUBLISHED, NOW));
    }

    @Test
    void withoutLockAndSources_unknownAvailability_illegalState() {
        holdingWorld();
        allowedReview();
        units.availability(new UnitAvailabilityFacts(UNIT, "P101", "RESERVED", false, List.of("01REV1")));

        assertThrows(IllegalStateException.class,
                () -> assembler().withoutLockAndSources(ROW, ListingState.UNPUBLISHED, NOW));
    }

    @Test
    void withoutLockAndSources_unitUnknownToProperty_noIds() {
        allowedReview();
        listings.putFreshness(LISTING, confirmedToday(), null);

        ListingConditions entry = assembler().withoutLockAndSources(ROW, ListingState.PUBLISHED, NOW);

        assertAll(
                () -> assertNull(entry.conditionsOrNull().unitAvailabilityOrNull()),
                () -> assertEquals(List.of(), entry.usableSourceIds()));
    }

    /** brokerage-agreement E05-S12 spec S12-D10: every form asks E05 at the instant its caller gives. */
    @Test
    void rightsPort_oneRequest_oneInstant() {
        holdingWorld();
        allowedReview();
        List<ListingRow> rows = List.of(ROW);
        Map<String, FreshnessSummary> freshness = Map.of(LISTING, confirmedToday());

        assertAll(
                () -> OneInstant.assertGiven("under the share lock", rights, NOW,
                        () -> assembler().underShareLock(ROW, ListingState.PUBLISHED, NOW)),
                () -> OneInstant.assertGiven("under the share lock with a record's summary", rights, NOW,
                        () -> assembler().underShareLock(ROW, ListingState.PUBLISHED, confirmedToday(), NOW)),
                () -> OneInstant.assertGiven("one listing", rights, NOW,
                        () -> assembler().fromOneRead(ROW, ListingState.PUBLISHED, NOW)),
                () -> OneInstant.assertGiven("one listing and its sources", rights, NOW,
                        () -> assembler().withoutLockAndSources(ROW, ListingState.PUBLISHED, NOW)),
                () -> OneInstant.assertGiven("a set in two reads", rights, NOW,
                        () -> assembler().withoutLock(rows, freshness, NOW)),
                () -> OneInstant.assertGiven("a set in one read", rights, NOW,
                        () -> assembler().fromOneRead(rows, freshness, NOW)));
    }

    /** E05's review allows, with the snapshot's terms in effect. */
    private void allowedReview() {
        rights.review(new AdvertisingReviewFacts(UNIT, AGREEMENT, false, true, List.of(), null, true, true,
                snapshotTerms(), null, null));
    }

    private static ListingRow row(String listingId, String unitId, String agreementId, ListingState state) {
        return new ListingRow(listingId, CODE, unitId, TransactionType.LONG_TERM_RENT, agreementId, state, "S1",
                CREATED, 7L);
    }

    private void reviewOf(ListingRow row, boolean ended, boolean allowed, List<String> groups,
                          AgreementTermsFacts.Terms inEffectOrNull) {
        rights.review(new AdvertisingReviewFacts(row.unitId(), row.agreementId(), ended, allowed, groups, null, true,
                true, inEffectOrNull, null, null));
    }

    /** E05's review allows, with the two photo items given. */
    private void photosOf(ListingRow row, boolean interior, boolean exterior) {
        rights.review(new AdvertisingReviewFacts(row.unitId(), row.agreementId(), false, true, List.of(), null, interior,
                exterior, snapshotTerms(), null, null));
    }

    /** The summaries by listing, also stored in the repository for the single form, which reads them there. */
    private Map<String, FreshnessSummary> freshnessOf(List<ListingRow> rows, List<FreshnessSummary> summaries) {
        Map<String, FreshnessSummary> byListing = new HashMap<>();
        for (int n = 0; n < rows.size(); n++) {
            byListing.put(rows.get(n).listingId(), summaries.get(n));
            listings.putFreshness(rows.get(n).listingId(), summaries.get(n), null);
        }
        return byListing;
    }

    /** What the single read form answers for each row with its stored state. */
    private List<ListingConditions> singleForms(List<ListingRow> rows) {
        return rows.stream().map(row -> new ListingConditions(row.listingId(),
                assembler().fromOneRead(row, row.storedState(), NOW), List.of(), null,
                new PhotoDisplayScope(true, true))).toList();
    }

    /** DisplayConditions names no fact in its text: each entry's facts as a comparable list. */
    private static List<List<Object>> conditionsOf(List<ListingConditions> entries) {
        return entries.stream().map(entry -> {
            DisplayConditions c = entry.conditionsOrNull();
            return c == null ? List.<Object>of() : List.<Object>of(c.state(), c.agreementEnded(), c.advertisingAllowed(),
                    c.agreementGroups(), String.valueOf(c.termsInEffectOrNull() != null),
                    String.valueOf(c.unitAvailabilityOrNull()), c.availabilityDiffers(), c.freshness());
        }).toList();
    }

    /** E05 allows with the snapshot's terms in effect, the unit available, a valid confirmation today. */
    private void holdingWorld() {
        rights.answer(new AdvertisingAnswerFacts(UNIT, AGREEMENT, false, true, List.of()));
        rights.terms(UNIT, AGREEMENT, new AgreementTermsFacts(false, snapshotTerms(), null, null));
        units.availability(new UnitAvailabilityFacts(UNIT, "P101", "AVAILABLE", false));
        listings.putFreshness(LISTING, confirmedToday(), null);
    }

    private static FreshnessSummary confirmedToday() {
        return new FreshnessSummary(FreshnessPolicy.today(NOW), true);
    }

    /** E05's terms equal to RevisionFixtures.inEffectTerms(), as E05 sends them. */
    static AgreementTermsFacts.Terms snapshotTerms() {
        return new AgreementTermsFacts.Terms(8_000_000L, "MONTHS", 2, null, 6, 1, List.of(
                new AgreementTermsFacts.Fee("Điện", "AMOUNT", 3_500L, "PER_KWH"),
                new AgreementTermsFacts.Fee("Internet", "INCLUDED", null, null),
                new AgreementTermsFacts.Fee("Nước", "PROVIDER_TARIFF", null, null)));
    }
}
