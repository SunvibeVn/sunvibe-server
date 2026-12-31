package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.sunvibe.outbox.OutboxConsumer;
import vn.sunvibe.outbox.OutboxConsumer.Delivery;
import vn.sunvibe.outbox.OutboxRetryPolicy;
import vn.sunvibe.shared.outbox.ListingChangedEvent;
import vn.sunvibe.shared.outbox.ListingPhotoRemovalEvent;

/**
 * What a delivery to {@code listing-photo-copies} does (listing-publish E06-S14 spec 5.7): the row is checked against the
 * exact shape of the listing's event before anything else, and what the use case throws goes to the outbox, which alerts
 * and tries again. No Spring.
 */
class ListingPhotoCopyAdapterTest {

	private final List<String> converged = new ArrayList<>();
	private final ListingPhotoCopyAdapter adapter = new ListingPhotoCopyAdapter(converged::add);

	@Test
	void deliver_ownEvent_useCaseAskedOnce() {
		adapter.deliver(Rows.of(ListingChangedEvent.TYPE));

		assertAll(
				() -> assertEquals(List.of(Rows.LISTING), converged),
				() -> assertEquals("listing-photo-copies", adapter.name()),
				() -> assertSame(OutboxRetryPolicy.REMOVAL, adapter.retryPolicy()));
	}

	@Test
	void deliver_eachOtherShape_refusedNamesNoValue() {
		Rows.assertEachOtherShapeRefused(adapter, ListingChangedEvent.TYPE, ListingPhotoRemovalEvent.TYPE);

		assertEquals(List.of(), converged);
	}

	@Test
	void deliver_useCaseFails_goesOut() {
		IllegalStateException failure = new IllegalStateException("the listing is held by another change");
		ListingPhotoCopyAdapter failing = new ListingPhotoCopyAdapter(listingId -> {
			throw failure;
		});

		assertSame(failure, assertThrows(IllegalStateException.class,
				() -> failing.deliver(Rows.of(ListingChangedEvent.TYPE))));
	}

	/** The rows of an event that carries a listing's id and nothing else, and each way to be another one. */
	static final class Rows {

		static final String LISTING = "01J000000000000000000000N1";
		private static final String OTHER = "01J000000000000000000000N2";

		private Rows() {
		}

		static Delivery of(String type) {
			return row(type, "listing", LISTING, Map.of("listingId", LISTING));
		}

		/** Each row has exactly one wrong part. */
		static void assertEachOtherShapeRefused(OutboxConsumer consumer, String type, String otherType) {
			Map<String, String> payload = Map.of("listingId", LISTING);
			List<Delivery> malformed = List.of(
					row(otherType, "listing", LISTING, payload),
					row(type, "unit", LISTING, payload),
					row(type, "listing", LISTING, Map.of()),
					row(type, "listing", LISTING, null),
					row(type, "listing", LISTING, Map.of("listingId", LISTING, "unitId", OTHER)),
					row(type, "listing", LISTING, Map.of("unitId", LISTING)),
					row(type, "listing", OTHER, payload),
					row(type, "listing", null, payload),
					row(type, "listing", "no-ulid", Map.of("listingId", "no-ulid")));

			for (int index = 0; index < malformed.size(); index++) {
				Delivery delivery = malformed.get(index);
				IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
						() -> consumer.deliver(delivery), "row " + index);
				assertNull(refused.getCause());
				for (String value : List.of(LISTING, OTHER, "no-ulid")) {
					assertFalse(refused.getMessage().contains(value), "row " + index + " holds a value");
				}
			}
		}

		private static Delivery row(String type, String aggregateType, String aggregateId, Map<String, String> payload) {
			return new Delivery(7L, type, 1, aggregateType, aggregateId, payload, Instant.parse("2026-12-26T03:00:00Z"),
					"corr-00000001", 1);
		}
	}
}
