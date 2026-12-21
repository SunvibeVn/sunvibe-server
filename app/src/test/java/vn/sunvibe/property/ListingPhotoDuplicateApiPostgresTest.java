package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.survey.MediaApiTestSupport;
import vn.sunvibe.survey.MediaApiTestSupport.Row;

/**
 * A file that may not become a photo of a listing, over HTTP on PostgreSQL (ADR-013 decision 1; listing-publish BR-5;
 * E06-S12 spec 3.5, 4.2, 4.3; S12-AC-1 to S12-AC-3): a survey photo or a copy of it, and a photo of a listing of another
 * property, refused before the upload and again when its bytes came; what stays allowed; and the job a received photo
 * gets. The survey photos have bytes of their own, since their rows go with their lead and not with a test. Needs Docker.
 */
class ListingPhotoDuplicateApiPostgresTest extends ListingPhotoApiTestBase {

	private static final String SAME_AS_SURVEY = "This file is a survey photo and cannot be used in a listing.";
	private static final String SAME_AS_OTHER_PROPERTY = "This file was already added to a listing of another property.";

	@Override
	String phonePrefix() {
		return "0860";
	}

	@Test
	void create_surveySourceOrVariant_409SameAsSurvey() throws Exception {
		ListingRevisionApiTestBase.Drafting draft = photoDraft();
		byte[] source = bytes(1_000, 21);
		byte[] copy = bytes(1_000, 22);
		String surveyPhoto = surveyPhoto(draft.chain(), source);
		jdbc.update("insert into survey_media_variants (media_id, variant, attempt, storage_key, sha256, size_bytes,"
				+ " width, height, processor_version, created_at) values (?, 'PREVIEW', 1, ?, ?, 1000, 400, 300, 'test-9', ?)",
				surveyPhoto, "media/" + surveyPhoto + "/1/PREVIEW", sha256(copy), Timestamp.from(now()));

		for (byte[] file : List.of(source, copy)) {
			assertRefused("PHOTO_SAME_AS_SURVEY", SAME_AS_SURVEY,
					createPhoto(sale, draft.listingId(), "1", photoBody(sale.userId(), file)));
		}

		assertEquals(0, photoCount(draft.listingId()));
	}

	/** Whatever became of the other photo, its bytes arrived. */
	@Test
	void create_otherProperty_409AlsoRemovedRejectedFailed() throws Exception {
		String elsewhere = photoDraft().listingId();
		String listingId = photoDraft().listingId();

		for (String state : List.of("RECEIVED", "removed", "READY", "REJECTED", "FAILED")) {
			String other = switch (state) {
				case "RECEIVED", "removed" -> insertPhotos(elsewhere, 1, sale.userId(), "RECEIVED", 1).getFirst();
				default -> finishedPhoto(elsewhere, state, "REJECTED".equals(state) ? "UNREADABLE" : null);
			};
			if ("removed".equals(state)) {
				assertEquals(204, removePhoto(sale, elsewhere, "1", other).status());
			}

			assertRefused("PHOTO_SAME_AS_OTHER_PROPERTY", SAME_AS_OTHER_PROPERTY,
					createPhoto(sale, listingId, "1", photoBody(sale.userId(), PHOTO)));

			jdbc.update("delete from listing_photos where id = ?", other);
		}
		assertEquals(0, photoCount(listingId));
	}

	/** A hash that was only announced belongs to no file yet. */
	@Test
	void create_otherPropertyWithoutBytes_201() throws Exception {
		insertPhotos(photoDraft().listingId(), 1, sale.userId(), "AWAITING_CONTENT", 1);
		String listingId = photoDraft().listingId();

		Result created = createPhoto(sale, listingId, "1", photoBody(sale.userId(), PHOTO));

		assertEquals(201, created.status(), created.rawBody());
	}

	/** Another photo with the same bytes arrives while these are stored: the object goes, the photo waits again. */
	@Test
	void commit_duplicateSinceTheCreate_409ObjectDeletedUnclaimed() throws Exception {
		String elsewhere = photoDraft().listingId();
		ListingRevisionApiTestBase.Drafting draft = photoDraft();
		String listingId = draft.listingId();
		byte[] ofSurvey = bytes(1_000, 23);

		assertRefusedAtCommit("PHOTO_SAME_AS_SURVEY", SAME_AS_SURVEY, listingId, ofSurvey,
				() -> surveyPhoto(draft.chain(), ofSurvey));
		assertRefusedAtCommit("PHOTO_SAME_AS_OTHER_PROPERTY", SAME_AS_OTHER_PROPERTY, listingId, PHOTO,
				() -> insertPhotos(elsewhere, 1, sale.userId(), "RECEIVED", 1));

		assertEquals(List.of(), photoHistory(listingId));
	}

	@Test
	void createAndCommit_sameListingOrOtherUnitOfProperty_accepted() throws Exception {
		ListingRevisionApiTestBase.Drafting draft = photoDraft();
		insertPhotos(otherListingOfProperty(draft.chain()), 1, sale.userId(), "RECEIVED", 1);

		assertReceived(uploaded(draft.listingId(), recorded(draft.listingId())));
		assertReceived(uploaded(draft.listingId(), recorded(draft.listingId())));

		assertEquals(2, photoCount(draft.listingId()));
	}

	@Test
	void create_sameFileAfterRemovalInSameListing_accepted() throws Exception {
		String listingId = photoDraft().listingId();
		String first = recorded(listingId);
		assertReceived(uploaded(listingId, first));
		assertEquals(204, removePhoto(sale, listingId, "1", first).status());

		assertReceived(uploaded(listingId, recorded(listingId)));
	}

	/** E06-S12 spec 3.2: the work is queued with the receipt, whether processing is on or, as here, off. */
	@Test
	void contentPut_accepted_oneDueJobOfTheUploader() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);
		assertEquals(List.of(), jobs(photoId));

		assertReceived(uploaded(listingId, photoId));

		Object receivedAt = photoRow(photoId).get("received_at");
		Map<String, Object> due = new HashMap<>();
		due.put("photo_id", photoId);
		due.put("uploaded_by", sale.userId());
		due.put("state", "PENDING");
		due.put("attempts", 0);
		due.put("limit_hits", 0);
		due.put("due_at", receivedAt);
		due.put("lease_token", null);
		due.put("last_run_at", null);
		due.put("last_code", null);
		due.put("created_at", receivedAt);
		due.put("finished_at", null);
		assertEquals(List.of(due), jobs(photoId));
	}

	/** What happens while an upload is held between its object and its commit. */
	private void assertRefusedAtCommit(String code, String message, String listingId, byte[] file, Runnable meanwhile)
			throws Exception {
		String photoId = recorded(listingId, photoBody(sale.userId(), file));
		PutGate gate = photoStore.holdNextPut();
		RawAnswer answer;
		try (RawPhotoUpload upload = openPhotoUpload(port(), sale, listingId, photoId, file.length, digest(file))) {
			upload.send(file);
			gate.awaitHeld();
			assertEquals(1, storedKeys(photoId).size(), "the object is written before the commit");
			meanwhile.run();
			gate.release();
			answer = upload.answer(30_000);
		}
		assertEquals(409, answer.status(), answer.toString());
		assertRefusal(code, message, answer.body());
		assertEquals(List.of(), storedKeys(photoId));
		assertAwaitingUnclaimed(photoId);
		assertEquals(List.of(), jobs(photoId));
	}

	private void assertRefused(String code, String message, Result answer) {
		assertEquals(409, answer.status(), answer.rawBody());
		assertRefusal(code, message, answer.body());
	}

	/** The whole body: nothing in it says which photo, listing, unit or person has the file. */
	private void assertRefusal(String code, String message, JsonNode body) {
		Map<String, Object> whole = new LinkedHashMap<>();
		whole.put("code", code);
		whole.put("message", message);
		whole.put("errors", List.of());
		whole.put("correlationId", body.path("correlationId").asString());
		assertEquals(api.json().valueToTree(whole), body);
	}

	/** A finished photo of the visit the chain's lead passed, with these bytes; its id. */
	private String surveyPhoto(Chain chain, byte[] bytes) {
		String checklistId = jdbc.queryForObject("select id from survey_checklists where lead_id = ?", String.class,
				chain.leadId());
		return new MediaApiTestSupport(fixture.checklists(), jdbc).insertPhoto(checklistId, sale.userId(), Row.READY,
				now().minusSeconds(300), sha256(bytes));
	}

	private List<Map<String, Object>> jobs(String photoId) {
		return jdbc.queryForList("select * from listing_photo_jobs where photo_id = ?", photoId);
	}
}
