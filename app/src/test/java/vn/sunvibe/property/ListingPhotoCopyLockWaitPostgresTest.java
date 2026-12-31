package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import vn.sunvibe.shared.transaction.ChangeInProgressException;

/**
 * How long the public photo copies wait for a listing that another transaction holds (SV-472; listing-publish E06-S14
 * spec 5.3, 5.4; S14-AC-21): the consumer of the listing's event, the step to live and the record of a failed attempt each
 * give up inside the limits of a command, so that no thread and no connection waits for as long as the row is held, and
 * nothing is lost by it. In a context of its own, whose two limits are short. Needs Docker.
 */
@TestPropertySource(properties = {"app.command.lock-wait=3s", "app.command.bound=7s"})
class ListingPhotoCopyLockWaitPostgresTest extends ListingPhotoCopyApiTestBase {

	@Override
	String phonePrefix() {
		return "0385";
	}

	/** The upper bounds are those of the limits and a margin; the row is held until the call has ended. */
	@Test
	void rowHeldElsewhere_eachOfTheThree_givesUpThenFinishes() throws Exception {
		PhotoListing listing = liveWithPhotos("BEDROOM");
		String photoId = listing.photo(0);

		try (Hold row = new Hold(ListingLockWaits.LISTING, listing.listingId())) {
			long start = System.nanoTime();
			Future<?> signal = executor.submit(() -> copySignals.converge(listing.listingId()));
			ExecutionException refused = assertThrows(ExecutionException.class, () -> resultOf(signal));
			assertInstanceOf(ChangeInProgressException.class, refused.getCause());
			assertEndedWithin(9_000, start);
		}
		assertEquals(List.of(), attempts(photoId));
		copySignals.converge(listing.listingId());
		assertEquals(List.of("1 COPYING null"), attempts(photoId));

		try (Hold row = new Hold(ListingLockWaits.LISTING, listing.listingId())) {
			long start = System.nanoTime();
			assertTrue(resultOf(executor.submit(photoCopies::copyNext)));
			assertEndedWithin(15_000, start);
		}
		assertEquals(List.of("1 COPYING null"), attempts(photoId));
		assertEquals(1, count("select count(*) from listing_photo_copies where photo_id = ? and lease_token is not null",
				photoId));

		assertEquals(1, jdbc.update("update listing_photo_copies set lease_until = ? where photo_id = ?",
				Timestamp.from(now().minusSeconds(1)), photoId));
		photoCopies.runDueWork();
		assertEquals(List.of("1 REMOVING LEASE_ENDED", "2 COPYING null"), attempts(photoId));
	}

	private static void assertEndedWithin(long limitMillis, long start) {
		long millis = ListingLockWaits.millisSince(start);
		assertTrue(millis < limitMillis, "ended after " + millis + " ms");
	}

	/** Each attempt of the photo: its number, its state and the code of its failure. */
	private List<String> attempts(String photoId) {
		return jdbc.query("select attempt_no, state, last_error_code from listing_photo_copies where photo_id = ?"
				+ " order by attempt_no", (row, number) -> row.getInt(1) + " " + row.getString(2) + " " + row.getString(3),
				photoId);
	}
}
