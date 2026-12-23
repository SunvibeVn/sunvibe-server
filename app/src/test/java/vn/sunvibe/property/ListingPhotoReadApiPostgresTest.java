package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;

/**
 * The photos of a Draft by how far their processing has come, over HTTP (listing-publish US-3 AC-2, US-2 AC-4, BR-5;
 * E06-S12 spec 3.3, 3.6, 3.7, 4.1; S12-AC-14): the status, the reason and the delay the staff read shows, and what a
 * finished photo is to the limit, to the submission and to its removal. Needs Docker.
 */
class ListingPhotoReadApiPostgresTest extends ListingPhotoApiTestBase {

	@Override
	String phonePrefix() {
		return "0870";
	}

	/** Spec 4.1: each status with exactly its own fields; every photo with its bytes counts towards the 20. */
	@Test
	void read_eachStatus_reasonDelayCountAndMayUpload() throws Exception {
		String listingId = photoDraft().listingId();
		String awaiting = recorded(listingId);
		String received = insertPhotos(listingId, 1, sale.userId(), "RECEIVED", 1).getFirst();
		String waitingLong = insertPhotos(listingId, 1, sale.userId(), "RECEIVED", 1).getFirst();
		setReceivedAt(waitingLong, now().minusSeconds(3 * 60));
		String ready = finishedPhoto(listingId, "READY", null);
		String rejected = finishedPhoto(listingId, "REJECTED", "MOTION_PHOTO");
		String failed = finishedPhoto(listingId, "FAILED", null);

		JsonNode body = read(listingId);

		assertEquals(api.json().valueToTree(List.of(
				item(awaiting, "AWAITING_CONTENT", null, false), item(received, "RECEIVED", null, false),
				item(waitingLong, "RECEIVED", null, true), item(ready, "READY", null, false),
				item(rejected, "REJECTED", "MOTION_PHOTO", false), item(failed, "FAILED", null, false))),
				body.path("photos"));
		assertEquals(api.json().valueToTree(Map.of("interior", true, "exterior", false, "advertisingAllowed", true)),
				body.path("consent"));
		assertTrue(body.path("intakePaused").isBoolean() && !body.path("intakePaused").asBoolean(), body.toString());
		assertTrue(body.path("servingEnabled").asBoolean(), body.toString());

		insertPhotos(listingId, 1, sale.userId(), "AWAITING_CONTENT", 13);
		assertTrue(read(listingId).path("mayUpload").asBoolean(), "19 photos");
		insertPhotos(listingId, 1, sale.userId(), "AWAITING_CONTENT", 1);
		JsonNode full = read(listingId);
		assertEquals(20, full.path("photos").size());
		assertFalse(full.path("mayUpload").asBoolean(), "20 photos, a rejected one among them");
		assertCode(409, "PHOTO_LIMIT_REACHED", createPhoto(sale, listingId, "1", photoBody(sale.userId(), PHOTO)));
	}

	/** S12-AC-14: a photo that was not accepted stops the submission until the Sale takes it out. */
	@Test
	void submit_rejectedOrFailedPhoto_422CoverUntilRemoved() throws Exception {
		for (String status : List.of("REJECTED", "FAILED")) {
			String listingId = photoDraft().listingId();
			completeDraft(listingId);
			String photoId = finishedPhoto(listingId, status, "REJECTED".equals(status) ? "UNREADABLE" : null);

			Result refused = submit(listingId);

			assertCode(422, "REVISION_NOT_SUBMITTABLE", refused);
			assertEntries(List.of("photoCover.REQUIRED", "photoFile.NOT_READY"), refused);
			assertEquals(List.of(), photoHistory(listingId), status);

			assertEquals(204, removePhoto(sale, listingId, "1", photoId).status(), status);

			assertEquals(List.of("PHOTO_REMOVED 1 " + sale.userId()), photoHistory(listingId), status);
			assertEquals(status, photoRow(photoId).get("status"));
			Result submitted = submit(listingId);
			assertEquals(200, submitted.status(), submitted.rawBody());
			assertEquals("PENDING_REVIEW", submitted.body().path("status").asString());
		}
	}

	private JsonNode read(String listingId) throws Exception {
		Result answer = readPhotos(sale, listingId, "1");
		assertEquals(200, answer.status(), answer.rawBody());
		return answer.body();
	}

	/** The whole answer of a photo of the fixtures: its details as every one of them has them, and what is its own. */
	private Map<String, Object> item(String photoId, String status, String reasonOrNull, boolean delayed) {
		Map<String, Object> row = photoRow(photoId);
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("photoId", photoId);
		item.put("status", status);
		item.put("spaceLabel", "BEDROOM");
		item.put("caption", null);
		item.put("capturedOn", today().toString());
		item.put("photographerId", sale.userId());
		item.put("photographerName", "Intake Sale");
		item.put("addedAt", instant(membershipRow(photoId).get("added_at")));
		item.put("uploadDeadline", "AWAITING_CONTENT".equals(status) ? instant(row.get("upload_deadline")) : null);
		item.put("sizeBytes", PHOTO.length);
		item.put("rejectionReason", reasonOrNull);
		item.put("processingDelayed", delayed);
		item.put("cover", false);
		return item;
	}

	private static String instant(Object timestamp) {
		return ((Timestamp) timestamp).toInstant().toString();
	}
}
