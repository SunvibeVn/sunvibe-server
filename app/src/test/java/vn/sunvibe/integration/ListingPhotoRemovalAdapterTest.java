package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import vn.sunvibe.integration.ListingPhotoCopyAdapterTest.Rows;
import vn.sunvibe.outbox.OutboxRetryPolicy;
import vn.sunvibe.shared.outbox.ListingChangedEvent;
import vn.sunvibe.shared.outbox.ListingPhotoRemovalEvent;

/**
 * What a delivery to {@code listing-photo-removal} does (listing-publish E06-S14 spec 5.7): the row is checked against the
 * exact shape of the removal event before anything else, and a removal that is not finished goes to the outbox, which
 * alerts and tries again without a limit. No Spring.
 */
class ListingPhotoRemovalAdapterTest {

	private final List<String> removed = new ArrayList<>();
	private final ListingPhotoRemovalAdapter adapter = new ListingPhotoRemovalAdapter(removed::add);

	@Test
	void deliver_ownEvent_useCaseAskedOnce() {
		adapter.deliver(Rows.of(ListingPhotoRemovalEvent.TYPE));

		assertAll(
				() -> assertEquals(List.of(Rows.LISTING), removed),
				() -> assertEquals("listing-photo-removal", adapter.name()),
				() -> assertSame(OutboxRetryPolicy.REMOVAL, adapter.retryPolicy()));
	}

	@Test
	void deliver_eachOtherShape_refusedNamesNoValue() {
		Rows.assertEachOtherShapeRefused(adapter, ListingPhotoRemovalEvent.TYPE, ListingChangedEvent.TYPE);

		assertEquals(List.of(), removed);
	}

	@Test
	void deliver_useCaseFails_goesOut() {
		IllegalStateException failure = new IllegalStateException("the removal is not finished");
		ListingPhotoRemovalAdapter failing = new ListingPhotoRemovalAdapter(listingId -> {
			throw failure;
		});

		assertSame(failure, assertThrows(IllegalStateException.class,
				() -> failing.deliver(Rows.of(ListingPhotoRemovalEvent.TYPE))));
	}
}
