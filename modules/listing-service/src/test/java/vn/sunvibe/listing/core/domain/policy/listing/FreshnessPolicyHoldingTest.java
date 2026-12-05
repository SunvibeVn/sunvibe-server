package vn.sunvibe.listing.core.domain.policy.listing;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The earliest confirmation date that can still hold (listing-search E07-S13 spec E07S13-D8: the SQL prefilter of the
 * public list): a valid confirmation of that date holds at {@code now} under listing-publish BR-11, one of the day
 * before does not, at every time of a Vietnam day.
 */
class FreshnessPolicyHoldingTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 5);

    @Test
    void earliestHoldingConfirmedOn_atDayBoundaries_agreesWithHolds() {
        for (LocalTime time : List.of(LocalTime.MIDNIGHT, LocalTime.NOON, LocalTime.of(23, 59, 59, 999_999_000))) {
            Instant now = LocalDateTime.of(DAY, time).atZone(FreshnessPolicy.ZONE).toInstant();

            LocalDate earliest = FreshnessPolicy.earliestHoldingConfirmedOn(now);

            assertTrue(FreshnessPolicy.holds(new FreshnessSummary(earliest, true), now), time + ": the earliest holds");
            assertFalse(FreshnessPolicy.holds(new FreshnessSummary(earliest.minusDays(1), true), now),
                    time + ": the day before does not");
        }
    }

    @Test
    void earliestHoldingConfirmedOn_fourteenDaysBeforeToday() {
        Instant now = LocalDateTime.of(DAY, LocalTime.of(9, 30)).atZone(FreshnessPolicy.ZONE).toInstant();

        assertEquals(LocalDate.of(2026, 11, 21), FreshnessPolicy.earliestHoldingConfirmedOn(now));
    }
}
