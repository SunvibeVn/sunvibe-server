package vn.sunvibe.listing.core.presentation.dto.response;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;

import org.junit.jupiter.api.Test;

class ListingHistoryItemResponseTest {

    /** SV-375 (2), listing-publish US-10 AC-4: a staff name is private; a row of the history does not print it. */
    @Test
    void toString_noStaffName() {
        String text = new ListingHistoryItemResponse("CREATED", 3, "STAFF", "Nguyễn Văn An",
                Instant.parse("2026-12-01T03:00:00Z")).toString();

        assertFalse(text.contains("Nguyễn"), text);
        assertTrue(text.contains("CREATED"), text);
    }
}
