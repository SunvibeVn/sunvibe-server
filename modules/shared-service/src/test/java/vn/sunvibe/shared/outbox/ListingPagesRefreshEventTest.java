package vn.sunvibe.shared.outbox;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The operator's event for every stored listing page (listing-detail E07-S4 spec 5.3, E07S4-D10): a fixed envelope. */
class ListingPagesRefreshEventTest {

    @Test
    void now_typeVersionModuleAggregateEmptyPayload() {
        OutboxEvent event = ListingPagesRefreshEvent.now();

        assertEquals("listing.pages-refresh", event.type());
        assertEquals(1, event.version());
        assertEquals("listing", event.sourceModule());
        assertEquals("listing_pages", event.aggregateType());
        assertEquals("all", event.aggregateId());
        assertEquals(Map.of(), event.payload());
        assertNull(event.dueAt());
    }
}
