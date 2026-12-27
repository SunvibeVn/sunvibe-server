package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.ListingConditions;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;
import vn.sunvibe.listing.core.testsupport.StubUnitInventoryPort;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CODE;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.NOW;

/**
 * The agreement's end date in the display facts (listing-publish E06-S16a spec E06S16a-D3, ST-11): both forms that read
 * E05's review answer carry its end date into the entry, also an entry whose other facts could not be read; null when
 * E05 answers nothing for the pair. Built as {@link DisplayConditionsAssemblerTest} builds the assembler.
 */
class DisplayConditionsAssemblerEndDateTest {

    private static final String UNIT = "01UNIT00000000000000000001";
    private static final String OTHER_UNIT = "01UNIT00000000000000000002";
    private static final String AGREEMENT = "01AGREEMENT000000000000001";
    private static final String OTHER_AGREEMENT = "01AGREEMENT000000000000002";
    private static final LocalDate END = LocalDate.of(2027, 3, 31);

    private final InMemoryListingRepository listings = new InMemoryListingRepository();
    private final StubUnitInventoryPort units = new StubUnitInventoryPort();
    private final StubAdvertisingRightPort rights = new StubAdvertisingRightPort().unitsFrom(units);

    private DisplayConditionsAssembler assembler() {
        return new DisplayConditionsAssembler(rights, units, listings);
    }

    @Test
    void withoutLock_reviewEndDate_inEachEntryNullWithoutReview() {
        rights.review(review(UNIT, AGREEMENT, List.of(), END));
        units.availability(available(UNIT));
        units.availability(available(OTHER_UNIT));
        ListingRow reviewed = row("01LISTING00000000000000001", UNIT, AGREEMENT);
        ListingRow unreviewed = row("01LISTING00000000000000002", OTHER_UNIT, OTHER_AGREEMENT);

        List<ListingConditions> entries = assembler().withoutLock(List.of(reviewed, unreviewed),
                Map.of(reviewed.listingId(), FreshnessSummary.none(), unreviewed.listingId(), FreshnessSummary.none()),
                NOW);

        assertAll(
                () -> assertTrue(entries.get(0).readable()),
                () -> assertEquals(END, entries.get(0).agreementEndDateOrNull()),
                () -> assertTrue(entries.get(1).readable()),
                () -> assertNull(entries.get(1).agreementEndDateOrNull()));
    }

    @Test
    void withoutLock_unreadableEntry_endDateKept() {
        rights.review(review(UNIT, AGREEMENT, List.of("NOT_A_GROUP"), END));
        units.availability(available(UNIT));
        ListingRow row = row("01LISTING00000000000000001", UNIT, AGREEMENT);

        List<ListingConditions> entries = assembler().withoutLock(List.of(row),
                Map.of(row.listingId(), FreshnessSummary.none()), NOW);

        assertAll(
                () -> assertFalse(entries.getFirst().readable()),
                () -> assertEquals(END, entries.getFirst().agreementEndDateOrNull()));
    }

    @Test
    void withoutLockAndSources_reviewEndDate_carried() {
        rights.review(review(UNIT, AGREEMENT, List.of(), END));
        units.availability(available(UNIT));
        ListingRow row = row("01LISTING00000000000000001", UNIT, AGREEMENT);

        ListingConditions entry = assembler().withoutLockAndSources(row, ListingState.PUBLISHED, NOW);

        assertAll(
                () -> assertTrue(entry.readable()),
                () -> assertEquals(END, entry.agreementEndDateOrNull()));
    }

    private static ListingRow row(String listingId, String unitId, String agreementId) {
        return new ListingRow(listingId, CODE, unitId, TransactionType.LONG_TERM_RENT, agreementId,
                ListingState.PUBLISHED, "S1", CREATED, 0L);
    }

    private static AdvertisingReviewFacts review(String unitId, String agreementId, List<String> groups,
                                                 LocalDate endDateOrNull) {
        return new AdvertisingReviewFacts(unitId, agreementId, false, groups.isEmpty(), groups, endDateOrNull, true,
                true, null, null, null);
    }

    private static UnitAvailabilityFacts available(String unitId) {
        return new UnitAvailabilityFacts(unitId, null, "AVAILABLE", false, List.of());
    }
}
