package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.ListingRevisionApiTestBase.Drafting;

/**
 * Recording, removing and reading the photos of a Draft over HTTP, and the staff a photo may name (listing-publish US-3
 * AC-1, AC-2, AC-4, BR-5; E06-S11 spec 4.2, 4.4 to 4.6; S11-AC-1 to S11-AC-4, S11-AC-6, S11-AC-7, S11-AC-11, S11-AC-13):
 * every answer of the four operations with its code, the roles, the one "not found", and what each leaves in the
 * database. Needs Docker.
 */
class ListingPhotoApiPostgresTest extends ListingPhotoApiTestBase {

	/** A caption that breaks two rules; no answer may hold it. */
	private static final String REFUSED_CAPTION = "Xem 0905.123.456 hoặc www.abc.vn";

	@Override
	String phonePrefix() {
		return "0864";
	}

	/** S11-AC-3, S11-AC-11, spec 4.2 rows 10 and 16: recorded and awaiting its bytes; the same request answers it again. */
	@Test
	void create_valid_201ThenSameBody200() throws Exception {
		String listingId = photoDraft().listingId();
		Map<String, Object> body = photoBodyWith("caption", "  Phòng ngủ nhìn ra vườn ");
		body.put("photographerId", leader.userId());

		Result first = createPhoto(sale, listingId, "1", body);

		assertEquals(201, first.status(), first.rawBody());
		JsonNode photo = first.body();
		String photoId = photo.path("photoId").asString();
		assertEquals("AWAITING_CONTENT", photo.path("status").asString());
		assertEquals("BEDROOM", photo.path("spaceLabel").asString());
		assertEquals("Phòng ngủ nhìn ra vườn", photo.path("caption").asString());
		assertEquals(today().toString(), photo.path("capturedOn").asString());
		assertEquals(leader.userId(), photo.path("photographerId").asString());
		assertEquals("Intake Leader", photo.path("photographerName").asString());
		assertEquals(PHOTO.length, photo.path("sizeBytes").asInt());
		assertEquals(Instant.parse(photo.path("addedAt").asString()).plus(60, ChronoUnit.MINUTES),
				Instant.parse(photo.path("uploadDeadline").asString()));
		assertEquals(sale.userId(), photoRow(photoId).get("uploaded_by"));
		assertEquals(sha256(PHOTO), photoRow(photoId).get("content_sha256"));
		assertNull(membershipRow(photoId).get("removed_at"));

		Result again = createPhoto(sale, listingId, "1", body);

		assertEquals(200, again.status(), again.rawBody());
		assertEquals(photo, again.body());
		assertEquals(1, photoCount(listingId));
		assertEquals(List.of(), photoHistory(listingId), "a photo joins the history when its bytes are received");
	}

	/** S11-AC-1: no token 401, a CUSTOMER 403, on each of the four operations. */
	@Test
	void photoOperations_noToken401WrongRole403() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);

		for (Result answer : everyOperation(null, listingId, "1", photoId)) {
			assertCode(401, "UNAUTHORIZED", answer);
		}
		for (Result answer : everyOperation(customer, listingId, "1", photoId)) {
			assertCode(403, "FORBIDDEN", answer);
		}
		assertEquals(1, photoCount(listingId));
		assertNull(membershipRow(photoId).get("removed_at"));
	}

	/** S11-AC-1, spec 3.1: the roles that read every listing do not work on its photos. */
	@Test
	void photoCommands_managerAdminReviewer_403() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);

		for (TestUser caller : List.of(manager, admin, reviewer)) {
			assertCode(403, "FORBIDDEN", createPhoto(caller, listingId, "1", photoBody(sale.userId(), PHOTO)));
			assertCode(403, "FORBIDDEN", removePhoto(caller, listingId, "1", photoId));
			assertCode(403, "FORBIDDEN", photographers(caller, listingId));
		}
		assertEquals(1, photoCount(listingId));
		assertNull(membershipRow(photoId).get("removed_at"));
	}

	/**
	 * S11-AC-1, listing BR-5, BR-16: another Sale's listing answers as an unknown one, and so do the malformed ids and
	 * numbers of the drafter's own.
	 */
	@Test
	void photoOperations_otherSaleListing_sameNotFound() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);
		JsonNode unknown = notFound(createPhoto(sale, UNKNOWN, "1", photoBody(sale.userId(), PHOTO)));

		List<Result> answers = new ArrayList<>(everyOperation(otherSale, listingId, "1", photoId));
		answers.addAll(everyOperation(sale, UNKNOWN, "1", photoId));
		answers.addAll(everyOperation(sale, "not-an-id", "1", photoId));
		for (String revisionNo : List.of("abc", "0", "99999999999", "2")) {
			answers.add(createPhoto(sale, listingId, revisionNo, photoBody(sale.userId(), PHOTO)));
			answers.add(removePhoto(sale, listingId, revisionNo, photoId));
			answers.add(readPhotos(sale, listingId, revisionNo));
		}
		answers.add(removePhoto(sale, listingId, "1", "not-an-id"));
		answers.add(removePhoto(sale, listingId, "1", UNKNOWN));

		for (Result answer : answers) {
			assertEquals(unknown, notFound(answer), answer.response().request().toString());
		}
		assertEquals(1, photoCount(listingId));
		assertNull(membershipRow(photoId).get("removed_at"));
	}

	/** Spec 4.2 rows 7, 9, 10b, 11, 12, 13: one code each, and no photo recorded. */
	@Test
	void create_eachConflict_409Code() throws Exception {
		String archived = photoDraft().listingId();
		archiveListing(archived);
		assertRefusedCreate("LISTING_ARCHIVED", archived, photoBody(sale.userId(), PHOTO));

		String submitted = photoDraft().listingId();
		completeAndSubmit(submitted);
		assertRefusedCreate("REVISION_NOT_DRAFT", submitted, photoBody(sale.userId(), PHOTO));

		String keyUsed = photoDraft().listingId();
		Map<String, Object> body = photoBody(sale.userId(), PHOTO);
		recorded(keyUsed, body);
		body.put("caption", "Phòng khách");
		assertRefusedCreate("IDEMPOTENCY_KEY_REUSED", keyUsed, body);

		Drafting withoutConsent = photoDraft();
		setPhotoConsent(withoutConsent.chain(), false, false);
		assertRefusedCreate("PHOTO_PERMISSION_OFF", withoutConsent.listingId(), photoBody(sale.userId(), PHOTO));
		setPhotoConsent(withoutConsent.chain(), null, false);
		assertRefusedCreate("PHOTO_PERMISSION_OFF", withoutConsent.listingId(), photoBody(sale.userId(), PHOTO));

		String interiorOnly = photoDraft().listingId();
		assertRefusedCreate("EXTERIOR_PERMISSION_OFF", interiorOnly, photoBodyWith("spaceLabel", "EXTERIOR"));

		String full = photoDraft().listingId();
		insertPhotos(full, 1, sale.userId(), "AWAITING_CONTENT", 10);
		insertPhotos(full, 1, sale.userId(), "RECEIVED", 10);
		assertRefusedCreate("PHOTO_LIMIT_REACHED", full, photoBody(sale.userId(), PHOTO));
	}

	/** Spec 4.2 rows 2 to 4: what is not JSON, not readable, not complete or breaks a property's rule. */
	@Test
	void create_malformedInvalidOrNotJson_400And415() throws Exception {
		String listingId = photoDraft().listingId();
		String path = photosPath(listingId, "1");

		Result notJson = api.send(api.request(sale, path).header("Content-Type", "text/plain")
				.POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(PHOTO))).build());
		assertCode(415, "MALFORMED_REQUEST", notJson);
		assertMalformed(postRaw(sale, path, "{\"uploadKey\":"));
		for (String property : photoBody(sale.userId(), PHOTO).keySet()) {
			Map<String, Object> incomplete = photoBody(sale.userId(), PHOTO);
			incomplete.remove(property);
			assertMalformed(createPhoto(sale, listingId, "1", incomplete));
		}
		Map<String, Object> broken = new LinkedHashMap<>();
		broken.put("takenAtUnit", false);
		broken.put("unitUnoccupied", false);
		broken.put("takenWhilePermitted", false);
		broken.put("uploadKey", "not-a-key");
		broken.put("capturedOn", "2026-02-30");
		broken.put("spaceLabel", "GARAGE");
		broken.put("caption", "a".repeat(101));
		broken.put("sizeBytes", 20L * 1024 * 1024 + 1);
		for (Map.Entry<String, Object> property : broken.entrySet()) {
			assertValidation(createPhoto(sale, listingId, "1", photoBodyWith(property.getKey(), property.getValue())),
					property.getKey(), null);
		}
		assertEquals(0, photoCount(listingId));
	}

	/** S11-AC-3, S11-AC-7, spec 4.2 row 14: every broken detail at once, in order, and never its value. */
	@Test
	void create_detailsRefused_422Entries() throws Exception {
		String listingId = photoDraft().listingId();
		Map<String, Object> broken = photoBodyWith("caption", REFUSED_CAPTION);
		broken.put("capturedOn", today().plusDays(1).toString());
		broken.put("photographerId", customer.userId());

		Result all = createPhoto(sale, listingId, "1", broken);

		assertCode(422, "PHOTO_DETAILS_REFUSED", all);
		assertEntries(List.of("capturedOn.IN_FUTURE", "photographerId.NOT_ACTIVE_STAFF", "caption.PHONE_NUMBER",
				"caption.LINK"), all);
		for (String value : List.of(REFUSED_CAPTION, "0905.123.456", "www.abc.vn", customer.userId())) {
			assertFalse(all.rawBody().contains(value), all.rawBody());
		}

		Result early = createPhoto(sale, listingId, "1", photoBodyWith("capturedOn", today().minusDays(61).toString()));

		assertCode(422, "PHOTO_DETAILS_REFUSED", early);
		assertEntries(List.of("capturedOn.TOO_EARLY"), early);
		assertEquals(0, photoCount(listingId));
		recorded(listingId, photoBodyWith("capturedOn", today().minusDays(60).toString()));
	}

	/** S11-AC-11, spec 4.2 row 15: 60 records in the last hour, the wait counted from the oldest of them. */
	@Test
	void create_sixtyFirstRecord_429RecordsRetryAfter() throws Exception {
		String listingId = photoDraft().listingId();
		List<String> earlier = insertPhotos(listingId, 1, sale.userId(), "AWAITING_CONTENT", 60);
		// none of them is live, so the 20 photos of a revision are not what refuses
		earlier.forEach(this::expire);
		setCreatedAt(earlier.getFirst(), now().minus(30, ChronoUnit.MINUTES));

		Result refused = createPhoto(sale, listingId, "1", photoBody(sale.userId(), PHOTO));

		assertCode(429, "RATE_LIMITED", refused);
		assertEntries(List.of("records"), refused);
		long wait = Long.parseLong(refused.header("Retry-After"));
		assertTrue(wait > 20 * 60 && wait <= 30 * 60, "Retry-After " + wait);
		assertEquals(60, photoCount(listingId));

		setCreatedAt(earlier.getFirst(), now().minus(61, ChronoUnit.MINUTES));
		recorded(listingId);
	}

	/** Spec 4.2 row 2: one byte above 16 KiB, announced or only counted while it is read; 16 KiB is taken. */
	@Test
	void create_sixteenKibBody_413() throws Exception {
		String listingId = photoDraft().listingId();
		byte[] tooLarge = padded(16 * 1024 + 1);

		assertCode(413, "PAYLOAD_TOO_LARGE", postJson(listingId, HttpRequest.BodyPublishers.ofByteArray(tooLarge)));
		assertCode(413, "PAYLOAD_TOO_LARGE", postJson(listingId,
				HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(tooLarge))));
		assertEquals(0, photoCount(listingId));

		Result taken = postJson(listingId, HttpRequest.BodyPublishers.ofByteArray(padded(16 * 1024)));
		assertEquals(201, taken.status(), taken.rawBody());
	}

	/** S11-AC-6, S11-AC-8, spec 4.4 rows 3 to 5: one code each, the photo still in its revision. */
	@Test
	void remove_eachConflict_409Code() throws Exception {
		String archived = photoDraft().listingId();
		String inArchived = recorded(archived);
		archiveListing(archived);
		assertRefusedRemoval("LISTING_ARCHIVED", archived, inArchived);

		String submitted = photoDraft().listingId();
		String expired = recorded(submitted);
		expire(expired);
		completeAndSubmit(submitted);
		assertRefusedRemoval("REVISION_NOT_DRAFT", submitted, expired);

		String receiving = photoDraft().listingId();
		String claimed = recorded(receiving);
		claim(claimed, now().plus(15, ChronoUnit.MINUTES));
		assertRefusedRemoval("MEDIA_UPLOAD_IN_PROGRESS", receiving, claimed);
	}

	/** S11-AC-6, S11-AC-10: out of the revision with one history row, its record and bytes kept; then no longer there. */
	@Test
	void remove_received_204OneRemovedRow() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);
		assertReceived(uploaded(listingId, photoId));

		Result removed = removePhoto(sale, listingId, "1", photoId);

		assertEquals(204, removed.status(), removed.rawBody());
		assertNotNull(membershipRow(photoId).get("removed_at"));
		assertEquals(sale.userId(), membershipRow(photoId).get("removed_by"));
		assertEquals("RECEIVED", photoRow(photoId).get("status"));
		assertEquals(1, storedKeys(photoId).size());
		List<String> history = List.of("PHOTO_ADDED 1 " + sale.userId(), "PHOTO_REMOVED 1 " + sale.userId());
		assertEquals(history, photoHistory(listingId));
		assertEquals(0, readPhotos(sale, listingId, "1").body().path("photos").size());

		notFound(removePhoto(sale, listingId, "1", photoId));
		assertEquals(history, photoHistory(listingId));
	}

	/**
	 * S11-AC-13, spec 4.5: a Draft shows its live photos in the order they were added, a submitted revision the received
	 * ones; mayUpload follows the consent, the limit and the Draft.
	 */
	@Test
	void read_draftAndSubmitted_membersConsentMayUpload() throws Exception {
		Drafting drafting = photoDraft();
		String listingId = drafting.listingId();
		String received = insertPhotos(listingId, 1, sale.userId(), "RECEIVED", 1).getFirst();
		String awaiting = insertPhotos(listingId, 1, sale.userId(), "AWAITING_CONTENT", 1).getFirst();
		String expired = insertPhotos(listingId, 1, sale.userId(), "AWAITING_CONTENT", 1).getFirst();
		expire(expired);
		String removed = insertPhotos(listingId, 1, sale.userId(), "RECEIVED", 1).getFirst();
		assertEquals(204, removePhoto(sale, listingId, "1", removed).status());

		JsonNode draft = assertPhotos(List.of(received, awaiting), true, true, readPhotos(sale, listingId, "1"));

		assertEquals(1, draft.path("revisionNo").asInt());
		assertEquals(20, draft.path("limit").asInt());
		assertFalse(draft.path("consent").path("exterior").asBoolean());
		assertEquals("RECEIVED", draft.path("photos").path(0).path("status").asString());
		assertTrue(draft.path("photos").path(0).path("uploadDeadline").isNull(), draft.toString());
		assertEquals("AWAITING_CONTENT", draft.path("photos").path(1).path("status").asString());
		assertFalse(draft.path("photos").path(1).path("uploadDeadline").isNull(), draft.toString());

		setPhotoConsent(drafting.chain(), true, true);
		assertTrue(readPhotos(sale, listingId, "1").body().path("consent").path("exterior").asBoolean());
		setPhotoConsent(drafting.chain(), false, false);
		assertPhotos(List.of(received, awaiting), false, false, readPhotos(sale, listingId, "1"));
		setPhotoConsent(drafting.chain(), true, false);
		List<String> twenty = new ArrayList<>(List.of(received, awaiting));
		twenty.addAll(insertPhotos(listingId, 1, sale.userId(), "AWAITING_CONTENT", 18));
		assertPhotos(twenty, true, false, readPhotos(sale, listingId, "1"));

		String submitted = photoDraft().listingId();
		completeAndSubmit(submitted);
		String kept = insertPhotos(submitted, 1, sale.userId(), "RECEIVED", 1).getFirst();
		insertPhotos(submitted, 1, sale.userId(), "AWAITING_CONTENT", 1);
		assertPhotos(List.of(kept), true, false, readPhotos(sale, submitted, "1"));
	}

	/** Spec 3.1, 4.5: whoever reads the revision reads its photos, and may add none. */
	@Test
	void read_managerAdminReviewer_200MayUploadFalse() throws Exception {
		String listingId = photoDraft().listingId();
		List<String> photoIds = List.of(recorded(listingId), recorded(listingId));
		assertPhotos(photoIds, true, true, readPhotos(sale, listingId, "1"));

		for (TestUser caller : List.of(manager, admin, reviewer)) {
			assertPhotos(photoIds, true, false, readPhotos(caller, listingId, "1"));
		}
	}

	/** Spec 4.6: who can sign in with a staff role, in Vietnamese name order, by id and name only. */
	@Test
	void photographers_drafter_activeStaffInOrder() throws Exception {
		String listingId = photoDraft().listingId();
		TestUser dang = survey.user("Đặng Chụp Ảnh", "SALE");
		TestUser dung = survey.user("Dũng Chụp Ảnh", "SALE");
		TestUser em = survey.user("Em Chụp Ảnh", "LISTING_REVIEWER");
		TestUser locked = survey.user("Khóa Chụp Ảnh", "SALE");
		jdbc.update("update users set user_status = 'LOCK' where id = ?", locked.userId());

		Result answer = photographers(sale, listingId);

		assertEquals(200, answer.status(), answer.rawBody());
		List<String> known = List.of(dung.userId(), dang.userId(), em.userId(), admin.userId(), leader.userId(),
				manager.userId(), otherSale.userId(), sale.userId(), reviewer.userId());
		List<String> listed = new ArrayList<>();
		answer.body().path("items").forEach(item -> listed.add(item.path("userId").asString()));
		assertEquals(known, listed.stream().filter(known::contains).toList());
		assertFalse(listed.contains(locked.userId()), "a locked account cannot sign in");
		assertFalse(listed.contains(customer.userId()), "a customer is no staff");
		JsonNode first = answer.body().path("items").path(listed.indexOf(dung.userId()));
		assertEquals("{\"userId\":\"" + dung.userId() + "\",\"displayName\":\"Dũng Chụp Ảnh\"}", first.toString());
	}

	/** Create, remove, read and photographers as the caller. */
	private List<Result> everyOperation(TestUser caller, String listingId, String revisionNo, String photoId)
			throws Exception {
		return List.of(createPhoto(caller, listingId, revisionNo, photoBody(sale.userId(), PHOTO)),
				removePhoto(caller, listingId, revisionNo, photoId), readPhotos(caller, listingId, revisionNo),
				photographers(caller, listingId));
	}

	/** The 404 without its correlation id, so two of them can be compared. */
	private static JsonNode notFound(Result answer) {
		assertCode(404, "NOT_FOUND", answer);
		ObjectNode body = (ObjectNode) answer.body().deepCopy();
		body.remove("correlationId");
		return body;
	}

	private void assertRefusedCreate(String code, String listingId, Map<String, Object> body) throws Exception {
		int before = photoCount(listingId);
		assertCode(409, code, createPhoto(sale, listingId, "1", body));
		assertEquals(before, photoCount(listingId), code);
	}

	private void assertRefusedRemoval(String code, String listingId, String photoId) throws Exception {
		Map<String, Object> before = membershipRow(photoId);
		assertCode(409, code, removePhoto(sale, listingId, "1", photoId));
		assertEquals(before, membershipRow(photoId), code);
		assertNull(before.get("removed_at"), code);
	}

	/** A 200 with exactly these photos in order, the interior consent and mayUpload; the body. */
	private static JsonNode assertPhotos(List<String> photoIds, boolean interior, boolean mayUpload, Result answer) {
		assertEquals(200, answer.status(), answer.rawBody());
		List<String> shown = new ArrayList<>();
		answer.body().path("photos").forEach(photo -> shown.add(photo.path("photoId").asString()));
		assertEquals(photoIds, shown, answer.rawBody());
		assertEquals(interior, answer.body().path("consent").path("interior").asBoolean(), answer.rawBody());
		assertEquals(mayUpload, answer.body().path("mayUpload").asBoolean(), answer.rawBody());
		return answer.body();
	}

	/** A valid create of that many bytes: spaces after the JSON. */
	private byte[] padded(int length) throws Exception {
		byte[] json = api.json().writeValueAsString(photoBody(sale.userId(), PHOTO)).getBytes(StandardCharsets.UTF_8);
		return (new String(json, StandardCharsets.UTF_8) + " ".repeat(length - json.length))
				.getBytes(StandardCharsets.UTF_8);
	}

	private Result postJson(String listingId, HttpRequest.BodyPublisher body) throws Exception {
		return api.send(api.request(sale, photosPath(listingId, "1")).header("Content-Type", "application/json")
				.POST(body).build());
	}
}
