package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;

/**
 * The photos in the live difference (listing-publish US-4 AC-2, BR-7; E06-S13 spec 4.8, 5.3; S13-AC-10), over HTTP on
 * PostgreSQL: what a copy of the live revision added, took out, reordered or gave another cover, each side with the
 * photos its photo list shows. Needs Docker.
 */
class ListingPhotoLiveDifferenceApiPostgresTest extends ListingPhotoApiTestBase {

	@Override
	String phonePrefix() {
		return "0856";
	}

	/** S13-AC-10: a photo in and one out, the two that stayed turned round, another cover; the photos after the title. */
	@Test
	void difference_addedRemovedCoverOrder_partPhotosLast() throws Exception {
		String listingId = photoDraft().listingId();
		String first = readyPhoto(listingId);
		String second = readyPhoto(listingId);
		String third = readyPhoto(listingId);
		live(listingId, List.of(first, second, third), first);
		copied(listingId);
		assertEquals(204, removePhoto(sale, listingId, "2", second).status());
		String added = readyInDraft(listingId);
		Result arranged = arrangePhotos(sale, listingId, "2", arrangementBody(List.of(added, third, first), third));
		assertEquals(204, arranged.status(), arranged.rawBody());
		Result saved = api.put(sale, LISTINGS + "/" + listingId + "/revisions/2/content",
				ListingRevisionApiTestBase.contentBody(dataVersion(listingId), "Phòng trọ mới, gần biển Mỹ Khê",
						ListingRevisionApiTestBase.DESCRIPTION, ListingRevisionApiTestBase.everyFeature()));
		assertEquals(200, saved.status(), saved.rawBody());
		submitDraft(listingId);

		JsonNode difference = difference(listingId);

		assertAll(
				() -> assertEquals("[\"TITLE\",\"PHOTOS\"]", difference.path("changedParts").toString()),
				() -> assertEquals(photos(List.of(added), List.of(second), true, true),
						difference.path("photos").toString()));
	}

	/** S13-AC-10: a copy sent as it came holds the live photos in the live order, with the live cover. */
	@Test
	void difference_samePhotos_noPart() throws Exception {
		String listingId = photoDraft().listingId();
		String first = readyPhoto(listingId);
		String second = readyPhoto(listingId);
		live(listingId, List.of(second, first), first);
		copied(listingId);
		submitDraft(listingId);

		JsonNode difference = difference(listingId);

		assertAll(
				() -> assertEquals("COMPARED", difference.path("comparison").asString()),
				() -> assertEquals("[]", difference.path("changedParts").toString()),
				() -> assertEquals(photos(List.of(), List.of(), false, false), difference.path("photos").toString()));
	}

	/**
	 * E06-S13 spec 4.8: a record whose bytes never came is on no side, neither the one placed first in the live revision
	 * nor the one that holds the cover of the submitted one; the photos both show stand as they stood, without a cover.
	 */
	@Test
	void difference_expiredRecordOnEitherSide_noDifference() throws Exception {
		String listingId = photoDraft().listingId();
		String first = readyPhoto(listingId);
		String second = readyPhoto(listingId);
		live(listingId, List.of(first, second), first);
		copied(listingId);
		submitDraft(listingId);
		String placed = expiredRecord(listingId, 1);
		assertEquals(1, jdbc.update("update listing_revision_photos set position = 1 where photo_id = ?", placed));
		assertEquals(1, jdbc.update("update listing_revision_photos set is_cover = false where listing_id = ?"
				+ " and revision_no = 1 and is_cover", listingId));
		String cover = expiredRecord(listingId, 2);
		chooseCover(listingId, 2, cover);

		JsonNode difference = difference(listingId);

		assertAll(
				() -> assertEquals(List.of(first, second), shownPhotos(listingId, "1")),
				() -> assertEquals(List.of(first, second), shownPhotos(listingId, "2")),
				() -> assertEquals("[]", difference.path("changedParts").toString()),
				() -> assertEquals(photos(List.of(), List.of(), false, false), difference.path("photos").toString()));
	}

	/** E06-S13 spec 4.8: of a Draft its live photos, so one still to be sent counts and one whose time is over does not. */
	@Test
	void difference_draftAsked_itsLivePhotos() throws Exception {
		String listingId = photoDraft().listingId();
		String first = readyPhoto(listingId);
		live(listingId, List.of(first), first);
		copied(listingId);
		String waiting = insertPhotos(listingId, 2, sale.userId(), "AWAITING_CONTENT", 1).getFirst();
		expiredRecord(listingId, 2);

		JsonNode difference = difference(listingId);

		assertAll(
				() -> assertEquals("[\"PHOTOS\"]", difference.path("changedParts").toString()),
				() -> assertEquals(photos(List.of(waiting), List.of(), false, false),
						difference.path("photos").toString()));
	}

	/** Revision 1 with these photos submitted and live; Live by SQL, since going live needs more than a review. */
	private void live(String listingId, List<String> photoIds, String coverPhotoId) throws Exception {
		arranged(listingId, photoIds, coverPhotoId);
		completeAndSubmit(listingId);
		assertEquals(1, jdbc.update("update listing_revisions set status = 'LIVE', went_live_at = ? where listing_id = ?"
				+ " and revision_no = 1", Timestamp.from(now()), listingId));
	}

	private void submitDraft(String listingId) throws Exception {
		Result submitted = api.post(sale, LISTINGS + "/" + listingId + "/revisions/2/submission",
				Map.of("dataVersion", dataVersion(listingId)));
		assertEquals(200, submitted.status(), submitted.rawBody());
	}

	/** A photo of Draft 2 whose processing ended READY; its stored copies are not read here. */
	private String readyInDraft(String listingId) {
		String photoId = insertPhotos(listingId, 2, sale.userId(), "RECEIVED", 1).getFirst();
		assertEquals(1, jdbc.update("update listing_photos set status = 'READY', finished_at = ? where id = ?",
				Timestamp.from(now()), photoId));
		return photoId;
	}

	/** A photo of the revision whose time to be sent is over without its bytes. */
	private String expiredRecord(String listingId, int revisionNo) {
		String photoId = insertPhotos(listingId, revisionNo, sale.userId(), "AWAITING_CONTENT", 1).getFirst();
		expire(photoId);
		return photoId;
	}

	private JsonNode difference(String listingId) throws Exception {
		Result answer = api.get(reviewer, LISTINGS + "/" + listingId + "/revisions/2/live-difference");
		assertEquals(200, answer.status(), answer.rawBody());
		return answer.body();
	}

	private static String photos(List<String> added, List<String> removed, boolean coverChanged, boolean orderChanged) {
		return "{\"addedPhotoIds\":" + json(added) + ",\"removedPhotoIds\":" + json(removed) + ",\"coverChanged\":"
				+ coverChanged + ",\"orderChanged\":" + orderChanged + "}";
	}

	private static String json(List<String> photoIds) {
		return photoIds.isEmpty() ? "[]" : "[\"" + String.join("\",\"", photoIds) + "\"]";
	}
}
