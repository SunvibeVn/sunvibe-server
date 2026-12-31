package vn.sunvibe.shared.outbox;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The event of a public copy that has to go (listing-publish E06-S14 spec 5.7; ADR-014 decision 2): the listing id only,
 * and never a due time, because a removal does not wait.
 */
class ListingPhotoRemovalEventTest {

    private static final String LISTING_ID = "01HZX3M5Q8R2T4V6W8Y0A2C4E6";

    @Test
    void now_listing_typeAggregateAndOnlyTheListingId() {
        OutboxEvent event = ListingPhotoRemovalEvent.now(LISTING_ID);

        assertEquals("listing.photo-removal", event.type());
        assertEquals(1, event.version());
        assertEquals("listing", event.sourceModule());
        assertEquals("listing", event.aggregateType());
        assertEquals(LISTING_ID, event.aggregateId());
        assertEquals(Map.of("listingId", LISTING_ID), event.payload());
        assertEquals(event.aggregateId(), event.payload().get(ListingPhotoRemovalEvent.LISTING_ID));
        assertNull(event.dueAt());
    }

    @Test
    void now_notAUlid_refused() {
        for (String listingId : new String[]{null, "", "   ", "01HZX3M5Q8R2T4V6W8Y0A2C4E", "01hzx3m5q8r2t4v6w8y0a2c4e6",
                "01HZX3M5Q8R2T4V6W8Y0A2C4EI"}) {
            assertThrows(IllegalArgumentException.class, () -> ListingPhotoRemovalEvent.now(listingId),
                    String.valueOf(listingId));
        }
    }

    @Test
    void factory_hasNoDueTime() {
        List<String> factories = Arrays.stream(ListingPhotoRemovalEvent.class.getDeclaredMethods())
                .filter(method -> Modifier.isStatic(method.getModifiers()) && !Modifier.isPrivate(method.getModifiers())
                        && method.getReturnType() == OutboxEvent.class)
                .map(ListingPhotoRemovalEventTest::signature).toList();

        assertEquals(List.of("now(String)"), factories);
    }

    private static String signature(Method method) {
        return method.getName() + "(" + String.join(", ",
                Arrays.stream(method.getParameterTypes()).map(Class::getSimpleName).toList()) + ")";
    }
}
