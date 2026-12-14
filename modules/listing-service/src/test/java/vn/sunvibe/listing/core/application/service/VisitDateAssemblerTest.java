package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.domain.model.listing.DisplayConditions;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.ListingConditions;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.UnitAvailability;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubVisitDatePort;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.NOW;

/**
 * The KT-1 date (listing-detail E07-S3 spec E07S3-D7): the latest date survey answers among an entry's usable sources,
 * none without one, no call for no id, one call per 250 distinct ids, and only the entries the caller passes.
 */
class VisitDateAssemblerTest {

    private static final String LISTING_A = "01LISTING0000000000000000A1";
    private static final String LISTING_B = "01LISTING0000000000000000B1";
    private static final String LISTING_C = "01LISTING0000000000000000C1";

    private final StubVisitDatePort port = new StubVisitDatePort();
    private final VisitDateAssembler assembler = new VisitDateAssembler(port);

    @Test
    void visitedOnOrNull_twoDates_latest() {
        port.withDate("01REV1", LocalDate.of(2026, 11, 20)).withDate("01REV2", LocalDate.of(2026, 11, 10));

        LocalDate date = assembler.visitedOnOrNull(entry(LISTING_A, "01REV1", "01REV2"));

        assertAll(
                () -> assertEquals(LocalDate.of(2026, 11, 20), date),
                () -> assertEquals(List.of(List.of("01REV1", "01REV2")), port.calls()));
    }

    @Test
    void visitedOnOrNull_noDateAnswered_null() {
        LocalDate date = assembler.visitedOnOrNull(entry(LISTING_A, "01REV1"));

        assertAll(
                () -> assertNull(date),
                () -> assertEquals(List.of(List.of("01REV1")), port.calls()));
    }

    @Test
    void visitedOnOrNull_noIds_nullNoCall() {
        port.withDate("01REV1", LocalDate.of(2026, 11, 20));

        LocalDate date = assembler.visitedOnOrNull(entry(LISTING_A));

        assertAll(
                () -> assertNull(date),
                () -> assertEquals(List.of(), port.calls()));
    }

    @Test
    void visitedOn_emptyOrIdless_noCall() {
        Map<String, LocalDate> none = assembler.visitedOn(List.of());
        Map<String, LocalDate> idless = assembler.visitedOn(List.of(entry(LISTING_A), entry(LISTING_B)));

        assertAll(
                () -> assertEquals(Map.of(), none),
                () -> assertEquals(Map.of(), idless),
                () -> assertEquals(List.of(), port.calls()));
    }

    @Test
    void visitedOn_251DistinctIds_twoCalls() {
        List<ListingConditions> entries = new ArrayList<>();
        for (int number = 1; number <= 251; number++) {
            entries.add(entry(String.format("01LISTING%017d", number), String.format("01REV%021d", number)));
        }
        port.withDate(String.format("01REV%021d", 251), LocalDate.of(2026, 11, 20));

        Map<String, LocalDate> dates = assembler.visitedOn(entries);

        assertAll(
                () -> assertEquals(List.of(250, 1), port.calls().stream().map(List::size).toList()),
                () -> assertEquals(Map.of(String.format("01LISTING%017d", 251), LocalDate.of(2026, 11, 20)), dates));
    }

    @Test
    void visitedOn_onlyGivenEntries_keyedByListing() {
        port.withDate("01REV1", LocalDate.of(2026, 11, 20)).withDate("01REV3", LocalDate.of(2026, 10, 1))
                .withDate("01REV9", LocalDate.of(2026, 12, 1));

        Map<String, LocalDate> dates = assembler.visitedOn(List.of(entry(LISTING_A, "01REV1"), entry(LISTING_B, "01REV2"),
                entry(LISTING_C, "01REV3")));

        assertAll(
                () -> assertEquals(Map.of(LISTING_A, LocalDate.of(2026, 11, 20), LISTING_C, LocalDate.of(2026, 10, 1)),
                        dates),
                () -> assertEquals(List.of(List.of("01REV1", "01REV2", "01REV3")), port.calls()));
    }

    @Test
    void visitedOn_sharedId_askedOnce() {
        port.withDate("01REV1", LocalDate.of(2026, 11, 20)).withDate("01REV2", LocalDate.of(2026, 11, 25));

        Map<String, LocalDate> dates = assembler.visitedOn(List.of(entry(LISTING_A, "01REV1"),
                entry(LISTING_B, "01REV1", "01REV2")));

        assertAll(
                () -> assertEquals(List.of(List.of("01REV1", "01REV2")), port.calls()),
                () -> assertEquals(Map.of(LISTING_A, LocalDate.of(2026, 11, 20), LISTING_B, LocalDate.of(2026, 11, 25)),
                        dates));
    }

    private static ListingConditions entry(String listingId, String... usableSourceIds) {
        return new ListingConditions(listingId, holding(), List.of(usableSourceIds));
    }

    /** Built as ListingDisplayPolicyTest builds its facts: every condition holds. */
    private static DisplayConditions holding() {
        return new DisplayConditions(ListingState.PUBLISHED, false, true, List.of(), RevisionFixtures.inEffectTerms(),
                UnitAvailability.AVAILABLE, false, new FreshnessSummary(FreshnessPolicy.today(NOW), true));
    }
}
