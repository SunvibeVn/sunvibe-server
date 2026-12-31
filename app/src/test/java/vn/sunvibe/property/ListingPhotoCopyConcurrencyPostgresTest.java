package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import vn.sunvibe.listing.core.application.command.ListingPauseCommand;
import vn.sunvibe.listing.core.application.command.ListingTakedownCommand;
import vn.sunvibe.listing.core.application.usecase.ListingStopCommandUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;

/**
 * The races of the public photo copies on PostgreSQL and a local public store (listing-publish BR-5, BR-13; E06-S14 spec
 * 5.12, R-1 to R-11; S14-AC-11, AC-24): whatever happens between the claim of an attempt and its step to live, no photo
 * becomes public that may not be, none has two live copies, and no file stays behind. Each order is forced with a gate at
 * a call of the store, a held commit or a held lock, never with a sleep, and every wait ends after 30 seconds. A Linux run
 * is required before the issue closes (SV-068). Needs Docker.
 */
@ExtendWith(OutputCaptureExtension.class)
class ListingPhotoCopyConcurrencyPostgresTest extends ListingPhotoCopyApiTestBase {

	private static final List<Integer> ANSWERING = List.of(200, 200);
	private static final List<Integer> GONE_404 = List.of(404, 404);
	private static final String ABANDONED = "REMOVING never live";

	/** The two commands of staff that take a whole listing off its page. */
	private enum Stop {
		PAUSE, TAKEDOWN
	}

	@Autowired
	private ListingStopCommandUseCase stops;

	@Override
	String phonePrefix() {
		return "0384";
	}

	// ==================== the photo may no longer be shown ====================

	/** R-1. */
	@Test
	void withdrawal_beforeTheStep_nothingGoesLive() throws Exception {
		PhotoListing listing = withAttempts("BEDROOM");
		String imageId = onlyImage(listing.photo(0));
		Gate written = publicPuts.after.hold(2);
		Future<Boolean> copy = executor.submit(photoCopies::copyNext);
		written.awaitHeld();
		assertEquals(ANSWERING, statuses(imageId));

		withdraw(listing.chain(), "INTERIOR");
		written.release();

		assertTrue(resultOf(copy));
		assertEquals(List.of(ABANDONED), records(listing.photo(0)));
		assertEquals(List.of(), shownImages(listing.listingId()));
		photoCopies.runDueWork();
		assertEquals(GONE_404, statuses(imageId));
	}

	/** R-2: the step has read that the owner permits the photo, so the withdrawal waits for the step's commit. */
	@Test
	void withdrawal_duringTheStep_waitsThenRemoved() throws Exception {
		PhotoListing listing = withAttempts("BEDROOM");
		Future<?> withdrawal;
		try (HeldCommit step = new HeldCommit(2, photoCopies::copyNext)) {
			withdrawal = executor.submit(() -> {
				withdraw(listing.chain(), "INTERIOR");
				return null;
			});
			awaitWaiters(1);
			assertFalse(withdrawal.isDone(), "the withdrawal ended while the step held the agreement");
		}
		resultOf(withdrawal);

		assertEquals(List.of("LIVE was live"), records(listing.photo(0)));
		assertEquals(List.of(), shownImages(listing.listingId()));
		settle(listing.listingId());
		assertEquals(List.of("GONE was live"), records(listing.photo(0)));
		assertEquals(GONE_404, statuses(onlyImage(listing.photo(0))));
	}

	/** R-3: the command first, then the step first. */
	@ParameterizedTest
	@EnumSource
	void pauseOrTakedown_eitherOrder_noLiveCopyLeft(Stop stop, CapturedOutput output) throws Exception {
		PhotoListing stoppedFirst = withAttempts("BEDROOM");
		int logged = output.getAll().length();
		Future<Boolean> copy;
		try (HeldCommand command = new HeldCommand(() -> run(stop, stoppedFirst.listingId()))) {
			copy = executor.submit(photoCopies::copyNext);
			awaitWaiters(1);
			assertFalse(copy.isDone(), "the step ended while the command held the listing");
		}

		assertTrue(resultOf(copy));
		assertEquals(List.of(ABANDONED), records(stoppedFirst.photo(0)));
		assertFalse(output.getAll().substring(logged).contains("LISTING_PHOTO_COPY_ATTEMPT_FAILED"),
				"an attempt whose listing was hidden is no failure");

		PhotoListing copiedFirst = withAttempts("BEDROOM");
		Future<?> command;
		try (HeldCommit step = new HeldCommit(2, photoCopies::copyNext)) {
			command = executor.submit(() -> run(stop, copiedFirst.listingId()));
			awaitWaiters(1);
			assertFalse(command.isDone(), "the command ended while the step held the listing");
		}
		resultOf(command);

		assertEquals(List.of("LIVE was live"), records(copiedFirst.photo(0)));
		settle(copiedFirst.listingId());
		assertEquals(List.of("GONE was live"), records(copiedFirst.photo(0)));
		assertEquals(GONE_404, statuses(onlyImage(copiedFirst.photo(0))));
	}

	/** R-6: the step asks the revision that is live now, not the one its attempt was recorded for. */
	@Test
	void newRevisionWithoutThePhoto_duringACopy_notLive() throws Exception {
		PhotoListing listing = withAttempts("BEDROOM");
		copied(listing.listingId());
		assertEquals(204, removePhoto(sale, listing.listingId(), "2", listing.photo(0)).status());
		Gate written = publicPuts.after.hold(2);
		Future<Boolean> copy = executor.submit(photoCopies::copyNext);
		written.awaitHeld();

		replacedByDraft(listing.listingId());
		written.release();

		assertTrue(resultOf(copy));
		assertEquals(List.of(ABANDONED), records(listing.photo(0)));
		assertEquals(List.of(), shownImages(listing.listingId()));
	}

	/** R-11: the mark first, then the step first; a mark takes nothing away that is public (spec 3.6). */
	@Test
	void mark_duringTheCopy_eitherOrder() throws Exception {
		PhotoListing markedFirst = withAttempts("BEDROOM");
		copied(markedFirst.listingId());
		Gate written = publicPuts.after.hold(2);
		Future<Boolean> copy = executor.submit(photoCopies::copyNext);
		written.awaitHeld();
		removedAsRuleBreaking(markedFirst.listingId(), markedFirst.photo(0));
		written.release();

		assertTrue(resultOf(copy));
		settle(markedFirst.listingId());
		assertEquals(List.of(ABANDONED), records(markedFirst.photo(0)));
		assertEquals(List.of(), shownImages(markedFirst.listingId()));

		PhotoListing copiedFirst = withAttempts("BEDROOM");
		copied(copiedFirst.listingId());
		Future<?> mark;
		try (HeldCommit step = new HeldCommit(2, photoCopies::copyNext)) {
			mark = executor.submit(() -> {
				removedAsRuleBreaking(copiedFirst.listingId(), copiedFirst.photo(0));
				return null;
			});
			awaitWaiters(1);
			assertFalse(mark.isDone(), "the mark was set while the step held the listing");
		}
		resultOf(mark);

		settle(copiedFirst.listingId());
		assertEquals(List.of("LIVE was live"), records(copiedFirst.photo(0)));
		assertEquals(List.of(onlyImage(copiedFirst.photo(0)) + " cover"), shownImages(copiedFirst.listingId()));
	}

	// ==================== one attempt, one copy ====================

	/** R-4: the second signal reads what the first one recorded. */
	@Test
	void twoSignals_atOnce_oneAttempt() throws Exception {
		PhotoListing listing = liveWithPhotos("BEDROOM");
		Future<?> second;
		try (HeldCommit first = new HeldCommit(1, () -> copySignals.converge(listing.listingId()))) {
			second = executor.submit(() -> copySignals.converge(listing.listingId()));
			awaitWaiters(1);
			assertFalse(second.isDone(), "the second signal ended while the first one held the listing");
		}

		resultOf(second);
		assertEquals(List.of("COPYING never live"), records(listing.photo(0)));
	}

	/**
	 * R-5: the pause ends the attempt whose files are still being written, and the photo that is shown again gets another
	 * one. The first worker comes to its step before the second signal is handled, or after it.
	 */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void hiddenAndShownAgain_duringACopy_neverTwoLive(boolean releasedAfterTheSecondSignal) throws Exception {
		PhotoListing listing = withAttempts("BEDROOM");
		String first = onlyImage(listing.photo(0));
		Gate firstFile = publicPuts.after.hold(1);
		Future<Boolean> copy = executor.submit(photoCopies::copyNext);
		firstFile.awaitHeld();

		pause(listing.listingId());
		copySignals.converge(listing.listingId());
		resume(listing.listingId());
		if (releasedAfterTheSecondSignal) {
			copySignals.converge(listing.listingId());
			firstFile.release();
			assertTrue(resultOf(copy));
		} else {
			firstFile.release();
			assertTrue(resultOf(copy));
			copySignals.converge(listing.listingId());
		}
		assertEquals(List.of(ABANDONED, "COPYING never live"), records(listing.photo(0)));
		assertTrue(photoCopies.copyNext());

		assertEquals(List.of(ABANDONED, "LIVE was live"), records(listing.photo(0)));
		String second = liveImage(listing.photo(0));
		assertNotEquals(first, second);
		assertEquals(List.of(second + " cover"), shownImages(listing.listingId()));
	}

	/** R-10: while one instance claims the only attempt, the other one finds nothing and does not wait for it. */
	@Test
	void twoInstances_oneDueAttempt_oneClaim() throws Exception {
		PhotoListing listing = withAttempts("BEDROOM");

		try (HeldCommit claim = new HeldCommit(1, photoCopies::copyNext)) {
			assertFalse(resultOf(executor.submit(photoCopies::copyNext)), "two claims of one attempt");
		}

		assertEquals(List.of("LIVE was live"), records(listing.photo(0)));
	}

	/** R-9: nobody knows any more whether the worker still writes, so its attempt is over when its lease is. */
	@Test
	void leaseEndedBeforeTheStep_neverLive() throws Exception {
		PhotoListing listing = withAttempts("BEDROOM");
		String imageId = onlyImage(listing.photo(0));
		Gate written = publicPuts.after.hold(2);
		Future<Boolean> copy = executor.submit(photoCopies::copyNext);
		written.awaitHeld();

		leaseEnded(imageId);
		written.release();

		assertTrue(resultOf(copy));
		assertEquals(List.of("COPYING never live"), records(listing.photo(0)));
		assertEquals(List.of(), shownImages(listing.listingId()));
		photoCopies.runDueWork();
		assertEquals(List.of("REMOVING never live LEASE_ENDED", "COPYING never live"), records(listing.photo(0)));
		assertEquals(GONE_404, statuses(imageId));
	}

	// ==================== the files in the store ====================

	/** R-7, first case: the list has the files of an attempt that is live by the time its record is read. */
	@Test
	void sweepDuringAGoLive_copyStays() throws Exception {
		PhotoListing listing = withAttempts("BEDROOM");
		Path stray = strayObject();
		Gate written = publicPuts.after.hold(2);
		Future<Boolean> copy = executor.submit(photoCopies::copyNext);
		written.awaitHeld();
		Gate listed = publicLists.after.hold(1);
		Future<?> sweep = executor.submit(photoSweep::sweep);
		listed.awaitHeld();

		written.release();
		assertTrue(resultOf(copy));
		listed.release();
		resultOf(sweep);

		assertSweptWithoutTheCopy(listing, stray);
	}

	/** R-7, second case: the attempt is recorded, written and live after the sweep began and before it lists. */
	@Test
	void sweepDuringAGoLive_recordedAfterTheSweepBegan_copyStays() throws Exception {
		PhotoListing listing = liveWithPhotos("BEDROOM");
		Path stray = strayObject();
		Gate beforeTheList = publicLists.before.hold(1);
		Future<?> sweep = executor.submit(photoSweep::sweep);
		beforeTheList.awaitHeld();

		copySignals.converge(listing.listingId());
		assertTrue(photoCopies.copyNext());
		beforeTheList.release();
		resultOf(sweep);

		assertSweptWithoutTheCopy(listing, stray);
	}

	/** R-8: the store answers late, so the file is there again after the first pass. */
	@Test
	void lateWrite_afterTheFirstPass_secondPassDeletes() throws Exception {
		PhotoListing listing = withAttempts("BEDROOM");
		String imageId = onlyImage(listing.photo(0));
		Path file = publicFolder().resolve(imageId).resolve(PREVIEW + ".jpg");
		publicPuts.loseNextAnswer();
		assertTrue(photoCopies.copyNext());
		byte[] written = Files.readAllBytes(file);
		photoCopies.runDueWork();
		assertFalse(Files.exists(file), "the first pass left the file");

		Files.createDirectories(file.getParent());
		Files.write(file, written);
		assertEquals(200, get(address(imageId, PREVIEW)).statusCode());
		assertEquals(1, jdbc.update("update listing_photo_copies set pass_due_at = ? where image_id = ?",
				Timestamp.from(now().minusSeconds(1)), imageId));
		photoCopies.runDueWork();

		assertEquals(List.of("GONE never live PUBLIC_STORE_UNAVAILABLE", "COPYING never live"),
				records(listing.photo(0)));
		assertEquals(GONE_404, statuses(imageId));
	}

	// ==================== helpers ====================

	/** A shown listing whose event was handled: each photo has an attempt that is due and that nobody claimed. */
	private PhotoListing withAttempts(String... labels) throws Exception {
		PhotoListing listing = liveWithPhotos(labels);
		copySignals.converge(listing.listingId());
		for (String photoId : listing.photoIds()) {
			assertEquals(List.of("COPYING never live"), records(photoId));
		}
		return listing;
	}

	/** Each attempt of the photo, oldest first: its state, whether it ever was live, and the code of its failure. */
	private List<String> records(String photoId) {
		return jdbc.queryForList("select state || case when live_at is null then ' never live' else ' was live' end"
				+ " || coalesce(' ' || last_error_code, '') from listing_photo_copies where photo_id = ?"
				+ " order by created_at, image_id", String.class, photoId);
	}

	/** The name of the only attempt the photo ever had. */
	private String onlyImage(String photoId) {
		return jdbc.queryForObject("select image_id from listing_photo_copies where photo_id = ?", String.class, photoId);
	}

	private void leaseEnded(String imageId) {
		assertEquals(1, jdbc.update("update listing_photo_copies set lease_until = ? where image_id = ?",
				Timestamp.from(now().minusSeconds(1)), imageId));
	}

	private void run(Stop stop, String listingId) {
		long version = dataVersion(listingId);
		switch (stop) {
			case PAUSE -> stops.pause(new ListingPauseCommand(listingId, version, "OWNER_DEFERRAL",
					ListingStopApiTestBase.STOP_NOTE), new ListingViewer(sale.userId(), Set.of("ROLE_SALE")));
			case TAKEDOWN -> stops.takeDown(new ListingTakedownCommand(listingId, version, "COMPLAINT",
					ListingStopApiTestBase.TAKEDOWN_NOTE), new ListingViewer(manager.userId(),
					Set.of("ROLE_SALES_MANAGER")));
		}
	}

	/** An object nobody recorded: that it is gone shows that the sweep came to its deletes. */
	private Path strayObject() throws Exception {
		Path stray = publicFolder().resolve("0".repeat(32)).resolve(PREVIEW + ".jpg");
		Files.createDirectories(stray.getParent());
		return Files.write(stray, PHOTO);
	}

	private void assertSweptWithoutTheCopy(PhotoListing listing, Path stray) throws Exception {
		assertFalse(Files.exists(stray), "the sweep deleted nothing");
		assertEquals(List.of("LIVE was live"), records(listing.photo(0)));
		String imageId = onlyImage(listing.photo(0));
		assertEquals(ANSWERING, statuses(imageId));
		assertEquals(List.of(imageId + " cover"), shownImages(listing.listingId()));
	}
}
