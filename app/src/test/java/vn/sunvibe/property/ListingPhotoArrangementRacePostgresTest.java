package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;

/**
 * An arrangement beside a removal and beside the submission, and a return beside a copy, on PostgreSQL (listing-publish
 * US-2 AC-5, AC-6, US-3 AC-4; E06-S13 spec 5.7; S13-AC-2, S13-AC-4). A transaction of the test holds the listing's row;
 * the second command starts only after the first is seen waiting, so they take the row in that order (after
 * {@link ListingPhotoConcurrencyPostgresTest}). Nothing sleeps to order two sides (testing.md). Needs Docker.
 */
class ListingPhotoArrangementRacePostgresTest extends ListingPhotoApiTestBase {

	@Override
	String phonePrefix() {
		return "0851";
	}

	/** The photo named as the cover went while the arrangement waited: nothing of it is written. */
	@Test
	void arrangeBehindRemoval_listChangedCoverStays() throws Exception {
		String listingId = photoDraft().listingId();
		String cover = readyPhoto(listingId);
		String other = readyPhoto(listingId);
		String removed = readyPhoto(listingId);
		arranged(listingId, List.of(cover, other, removed), cover);
		Future<Result> removal;
		Future<Result> arrangement;
		try (Hold row = holdListing(listingId)) {
			removal = started(() -> removePhoto(sale, listingId, "1", removed));
			awaitWaiters(1);
			arrangement = started(() -> arrangePhotos(sale, listingId, "1",
					arrangementBody(List.of(removed, other, cover), removed)));
			awaitWaiters(2);
		}

		assertEquals(204, answerOf(removal).status());
		assertCode(409, "PHOTO_LIST_CHANGED", answerOf(arrangement));
		assertEquals(List.of(cover + " cover", other), shownPhotos(listingId));
		assertEquals(List.of("PHOTOS_ARRANGED 1 " + sale.userId(), "PHOTO_REMOVED 1 " + sale.userId()),
				photoHistory(listingId));
	}

	/** The photo just made the cover goes behind the arrangement: the order stays and no photo is the cover. */
	@Test
	void removeBehindArrangement_removedAndNoCover() throws Exception {
		String listingId = photoDraft().listingId();
		String first = readyPhoto(listingId);
		String second = readyPhoto(listingId);
		String cover = readyPhoto(listingId);
		Future<Result> arrangement;
		Future<Result> removal;
		try (Hold row = holdListing(listingId)) {
			arrangement = started(() -> arrangePhotos(sale, listingId, "1",
					arrangementBody(List.of(cover, second, first), cover)));
			awaitWaiters(1);
			removal = started(() -> removePhoto(sale, listingId, "1", cover));
			awaitWaiters(2);
		}

		assertEquals(204, answerOf(arrangement).status());
		assertEquals(204, answerOf(removal).status());
		assertEquals(List.of(second, first), shownPhotos(listingId));
		assertEquals(List.of("PHOTOS_ARRANGED 1 " + sale.userId(), "PHOTO_REMOVED 1 " + sale.userId()),
				photoHistory(listingId));
	}

	/** listing-publish US-2 AC-5: the arrangement that waited behind the submission finds no Draft. */
	@Test
	void arrangeBehindSubmission_notDraftNothingWritten() throws Exception {
		String listingId = photoDraft().listingId();
		completeDraft(listingId);
		String first = readyPhoto(listingId);
		String second = readyPhoto(listingId);
		arranged(listingId, List.of(first, second), first);
		List<Map<String, Object>> before = memberships(listingId);
		Future<Result> submission;
		Future<Result> arrangement;
		try (Hold row = holdListing(listingId)) {
			submission = started(() -> submit(listingId));
			awaitWaiters(1);
			arrangement = started(() -> arrangePhotos(sale, listingId, "1",
					arrangementBody(List.of(second, first), second)));
			awaitWaiters(2);
		}

		assertEquals(200, answerOf(submission).status());
		assertCode(409, "REVISION_NOT_DRAFT", answerOf(arrangement));
		assertEquals(before, memberships(listingId));
		assertEquals(1, photoHistory(listingId).size());
	}

	/** listing-publish US-2 AC-4: the submission that waited behind the first choice of a cover sees that cover. */
	@Test
	void submitBehindArrangement_firstCover_submitted() throws Exception {
		String listingId = photoDraft().listingId();
		completeDraft(listingId);
		String photoId = readyPhoto(listingId);
		Future<Result> arrangement;
		Future<Result> submission;
		try (Hold row = holdListing(listingId)) {
			arrangement = started(() -> arrangePhotos(sale, listingId, "1", arrangementBody(List.of(photoId), photoId)));
			awaitWaiters(1);
			submission = started(() -> submit(listingId));
			awaitWaiters(2);
		}

		assertEquals(204, answerOf(arrangement).status());
		Result submitted = answerOf(submission);
		assertEquals(200, submitted.status(), submitted.rawBody());
		assertEquals("PENDING_REVIEW", submitted.body().path("status").asString());
		assertEquals(List.of(photoId + " cover"), shownPhotos(listingId));
	}

	/**
	 * listing-publish US-2 AC-6: the revision is still Pending review while its return waits, so a copy is refused at once;
	 * the first copy that can be made follows the return and leaves the named photo out.
	 */
	@Test
	void returnWaits_copyOfReviewedRevisionRefused_laterCopyLeavesPhotoOut() throws Exception {
		String listingId = photoDraft().listingId();
		String named = readyPhoto(listingId);
		String kept = readyPhoto(listingId);
		arranged(listingId, List.of(named, kept), kept);
		completeAndSubmit(listingId);
		Map<String, Object> body = ListingReviewApiTestBase.returnBody(dataVersion(listingId),
				List.of("PHOTO_NOT_ACCEPTED"), ListingReviewApiTestBase.NOTE);
		body.put("notAcceptedPhotoIds", List.of(named));
		Future<Result> decision;
		try (Hold row = holdListing(listingId)) {
			decision = started(() -> decide(reviewer, listingId, "1", body));
			awaitWaiters(1);
			assertCode(409, "REVISION_NOT_COPYABLE", copyRevision(listingId, "1"));
			assertFalse(decision.isDone());
		}

		Result returned = answerOf(decision);
		assertEquals(200, returned.status(), returned.rawBody());
		copied(listingId);
		assertEquals(List.of(kept + " cover"), shownPhotos(listingId, "2"));
	}

	private List<Map<String, Object>> memberships(String listingId) {
		return jdbc.queryForList("select * from listing_revision_photos where listing_id = ? order by photo_id", listingId);
	}

	/** The listing's row held as the photo commands and the submission lock it. */
	private Hold holdListing(String listingId) throws Exception {
		return new Hold("select 1 from listings where id = ? for update", listingId);
	}

	private <T> Future<T> started(Callable<T> command) {
		return executor.submit(command);
	}

	private static <T> T answerOf(Future<T> answer) throws Exception {
		return answer.get(60, TimeUnit.SECONDS);
	}
}
