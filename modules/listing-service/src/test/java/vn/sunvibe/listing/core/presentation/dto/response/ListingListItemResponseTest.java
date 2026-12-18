package vn.sunvibe.listing.core.presentation.dto.response;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The text of a list row names no reason and no group (listing-publish BR-17; E06-S16a spec 5.4), as
 * {@link ListingDisplayAnswerResponse}'s does; nor does the text of the list that holds it.
 */
class ListingListItemResponseTest {

    @Test
    void toString_namesNoReasonOrGroup() {
        ListingListItemResponse item = new ListingListItemResponse("01L00000000000000000000001", "TD-7K3M-Q9TX",
                "PUBLISHED", Instant.parse("2026-12-01T03:00:00Z"), false, true,
                List.of("ADVERTISING_RIGHT", "FRESHNESS"), List.of("SUSPENDED"), true, true,
                LocalDate.of(2027, 3, 31));
        String itemText = item.toString();
        String listText = new ListingListResponse(List.of(item), true, "01L00000000000000000000001").toString();

        assertAll(
                () -> assertFalse(itemText.contains("ADVERTISING_RIGHT"), itemText),
                () -> assertFalse(itemText.contains("FRESHNESS"), itemText),
                () -> assertFalse(itemText.contains("SUSPENDED"), itemText),
                () -> assertFalse(listText.contains("ADVERTISING_RIGHT"), listText),
                () -> assertFalse(listText.contains("SUSPENDED"), listText));
    }
}
