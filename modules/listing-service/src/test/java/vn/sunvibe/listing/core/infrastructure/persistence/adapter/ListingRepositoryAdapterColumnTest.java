package vn.sunvibe.listing.core.infrastructure.persistence.adapter;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The column readers of the listing job's native statements (listing-publish E06-S7c plan E06S7c-P7): each reads the
 * types a driver may hand back for its column and refuses any other type, so a surprise fails the chunk instead of
 * deciding a verdict (fail closed).
 */
class ListingRepositoryAdapterColumnTest {

    private static final Instant INSTANT = Instant.parse("2026-11-28T03:15:00.123456Z");
    private static final LocalDate DAY = LocalDate.parse("2026-11-28");

    @Test
    void columnValues_knownTypesRead_othersRefused() {
        assertAll(
                () -> assertEquals(INSTANT, ListingRepositoryAdapter.instantOf(INSTANT), "Instant"),
                () -> assertEquals(INSTANT, ListingRepositoryAdapter.instantOf(INSTANT.atOffset(ZoneOffset.ofHours(7))),
                        "OffsetDateTime"),
                () -> assertEquals(INSTANT, ListingRepositoryAdapter.instantOf(Timestamp.from(INSTANT)), "Timestamp"),
                () -> assertEquals(DAY, ListingRepositoryAdapter.dateOf(DAY), "LocalDate"),
                () -> assertEquals(DAY, ListingRepositoryAdapter.dateOf(Date.valueOf(DAY)), "java.sql.Date"),
                () -> assertEquals(3L, ListingRepositoryAdapter.longOf(3), "Integer"),
                () -> assertEquals(3L, ListingRepositoryAdapter.longOf(3L), "Long"),
                () -> assertEquals(3L, ListingRepositoryAdapter.longOf(new BigDecimal("3")), "BigDecimal"),
                () -> assertThrows(IllegalStateException.class, () -> ListingRepositoryAdapter.instantOf("x")),
                () -> assertThrows(IllegalStateException.class, () -> ListingRepositoryAdapter.dateOf(Instant.EPOCH)),
                () -> assertThrows(IllegalStateException.class, () -> ListingRepositoryAdapter.longOf("3")));
    }
}
