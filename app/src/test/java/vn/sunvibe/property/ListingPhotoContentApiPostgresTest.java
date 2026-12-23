package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.ListingRevisionApiTestBase.Drafting;

/**
 * The content upload of a photo over a real HTTP stack (listing-publish US-3 AC-1, AC-2; E06-S11 spec 4.3; S11-AC-2,
 * S11-AC-3, S11-AC-5, S11-AC-8, S11-AC-11, S11-AC-18; SV-069): every answer with its code, the connection closed after a
 * refusal given before the body is read, and what a refused upload leaves: no object, the photo free again. A refusal
 * before the body is asked for with the head of the request only, so an upload that is let in answers nothing in time.
 * The announced bodies are small: Tomcat itself closes the connection of a large body nobody read. Needs Docker.
 */
class ListingPhotoContentApiPostgresTest extends ListingPhotoApiTestBase {

	private static final int AT_ONCE = 10_000;

	@Override
	String phonePrefix() {
		return "0866";
	}

	/** S11-AC-5, S11-AC-10, spec 4.3 row 22: the bytes in the listing's own quarantine, one history row. */
	@Test
	void contentPut_valid_202ReceivedOnePhotoAdded() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);

		RawAnswer answer = uploaded(listingId, photoId);

		assertReceived(answer);
		assertEquals(photoId, answer.body().path("photoId").asString());
		assertTrue(answer.body().path("uploadDeadline").isNull(), answer.toString());
		Map<String, Object> row = photoRow(photoId);
		assertEquals("RECEIVED", row.get("status"));
		assertNotNull(row.get("received_at"));
		assertNull(row.get("claim_token"));
		assertEquals(1, storedKeys(photoId).size());
		assertArrayEquals(PHOTO, storedBytes((String) row.get("quarantine_key")));
		assertEquals(List.of(), spooledBodies());
		assertEquals(List.of("PHOTO_ADDED 1 " + sale.userId()), photoHistory(listingId));
	}

	/** S11-AC-1, S11-AC-18, spec 4.3 row 1: refused by the security chain or the role gate, small or large. */
	@Test
	void contentPut_customerOrNoToken_closedBeforeBody() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);

		for (long length : List.of((long) PHOTO.length, LARGE_LENGTH)) {
			assertClosed(401, "UNAUTHORIZED", refused(null, listingId, photoId, length, digest(PHOTO)));
			assertClosed(403, "FORBIDDEN", refused(customer, listingId, photoId, length, digest(PHOTO)));
		}
		assertAwaitingUnclaimed(photoId);
	}

	/** S11-AC-1: the roles that read every listing send no bytes. */
	@Test
	void contentPut_managerAdminReviewer_403Closed() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);

		for (TestUser caller : List.of(manager, admin, reviewer)) {
			assertClosed(403, "FORBIDDEN", refused(caller, listingId, photoId));
		}
		assertAwaitingUnclaimed(photoId);
	}

	/** S11-AC-1, listing BR-5, BR-16: another Sale's listing answers as an unknown one. */
	@Test
	void contentPut_otherSaleListing_notFoundClosed() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);

		RawAnswer other = refused(otherSale, listingId, photoId);
		RawAnswer unknown = refused(otherSale, UNKNOWN, photoId);

		assertClosed(404, "NOT_FOUND", other);
		assertClosed(404, "NOT_FOUND", unknown);
		assertEquals(unknown.body().path("message"), other.body().path("message"));
		assertEquals(0, other.body().path("errors").size(), other.toString());
		assertAwaitingUnclaimed(photoId);
	}

	/** Spec 4.3 row 8: the drafter on a photo someone else recorded, on one removed, and on ids that name none. */
	@Test
	void contentPut_notUploaderOrRemoved_notFoundClosed() throws Exception {
		String listingId = photoDraft().listingId();
		String ofAnother = recorded(listingId);
		setUploader(ofAnother, leader.userId());
		String removed = recorded(listingId);
		assertEquals(204, removePhoto(sale, listingId, "1", removed).status());
		String photoId = recorded(listingId);

		assertClosed(404, "NOT_FOUND", refused(sale, listingId, ofAnother));
		assertClosed(404, "NOT_FOUND", refused(sale, listingId, removed));
		assertClosed(404, "NOT_FOUND", refused(sale, "not-an-id", photoId));
		assertClosed(404, "NOT_FOUND", refused(sale, listingId, "not-an-id"));
		assertClosed(404, "NOT_FOUND", refused(sale, listingId, UNKNOWN));
		assertAwaitingUnclaimed(ofAnother);
		assertAwaitingUnclaimed(photoId);
	}

	/** S11-AC-5: the bytes go to the store with no transaction open. */
	@Test
	void contentPut_storing_noTransactionActive() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);

		assertReceived(uploaded(listingId, photoId));

		assertEquals(List.of(false), photoStore.transactionActivePerPut());
	}

	/** S11-AC-18, spec 4.3 rows 2 to 5: the first broken header answers, its name the field. */
	@Test
	void contentPut_headerRefusals_closed() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);
		String type = "Content-Type: application/octet-stream";
		String length = "Content-Length: " + PHOTO.length;
		String digest = "Content-Digest: " + digest(PHOTO);

		assertClosed(415, "MALFORMED_REQUEST", "Content-Type",
				refused(listingId, photoId, List.of("Content-Type: image/jpeg", length, digest)));
		assertClosed(415, "MALFORMED_REQUEST", "Content-Type", refused(listingId, photoId, List.of(length, digest)));
		assertClosed(400, "MALFORMED_REQUEST", "Content-Length", refused(listingId, photoId, List.of(type, digest)));
		assertClosed(400, "MALFORMED_REQUEST", "Content-Length",
				refused(listingId, photoId, List.of(type, "Transfer-Encoding: chunked", digest)));
		assertClosed(413, "PAYLOAD_TOO_LARGE",
				refused(listingId, photoId, List.of(type, "Content-Length: " + (20L * 1024 * 1024 + 1), digest)));
		assertClosed(400, "MALFORMED_REQUEST", "Content-Digest", refused(listingId, photoId, List.of(type, length)));
		assertClosed(400, "MALFORMED_REQUEST", "Content-Digest",
				refused(listingId, photoId, List.of(type, length, "Content-Digest: sha-256=:not base64:")));
		assertAwaitingUnclaimed(photoId);
	}

	/** S11-AC-2, S11-AC-8, S11-AC-18, spec 4.3 rows 9 to 12 and 14: refused by the state read behind the lock. */
	@Test
	void contentPut_claimRefusals_409Closed() throws Exception {
		String archived = photoDraft().listingId();
		String inArchived = recorded(archived);
		archiveListing(archived);
		assertClosed(409, "LISTING_ARCHIVED", refused(sale, archived, inArchived));

		String submitted = photoDraft().listingId();
		String inSubmitted = recorded(submitted);
		expire(inSubmitted);
		completeAndSubmit(submitted);
		assertClosed(409, "REVISION_NOT_DRAFT", refused(sale, submitted, inSubmitted));

		Drafting drafting = photoDraft();
		String listingId = drafting.listingId();
		String received = insertPhotos(listingId, 1, sale.userId(), "RECEIVED", 1).getFirst();
		assertClosed(409, "MEDIA_CONTENT_ALREADY_RECEIVED", refused(sale, listingId, received));
		String expired = recorded(listingId);
		expire(expired);
		assertClosed(409, "MEDIA_UPLOAD_EXPIRED", refused(sale, listingId, expired));
		String claimed = recorded(listingId);
		claim(claimed, now().plus(15, ChronoUnit.MINUTES));
		assertClosed(409, "MEDIA_UPLOAD_IN_PROGRESS", refused(sale, listingId, claimed));

		String interior = recorded(listingId);
		setPhotoConsent(drafting.chain(), true, true);
		String exterior = recorded(listingId, photoBodyWith("spaceLabel", "EXTERIOR"));
		setPhotoConsent(drafting.chain(), true, false);
		assertClosed(409, "EXTERIOR_PERMISSION_OFF", refused(sale, listingId, exterior));
		setPhotoConsent(drafting.chain(), false, false);
		assertClosed(409, "PHOTO_PERMISSION_OFF", refused(sale, listingId, interior));
		assertAwaitingUnclaimed(exterior);
		assertAwaitingUnclaimed(interior);
	}

	/** S11-AC-5, spec 4.3 row 13: the bytes announced are not the file recorded. */
	@Test
	void contentPut_recordMismatch_400Closed() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);

		assertClosed(400, "MALFORMED_REQUEST", "Content-Length",
				refused(sale, listingId, photoId, PHOTO.length + 1, digest(PHOTO)));
		assertClosed(400, "MALFORMED_REQUEST", "Content-Digest",
				refused(sale, listingId, photoId, PHOTO.length, digest(bytes(PHOTO.length, 12))));
		assertAwaitingUnclaimed(photoId);
	}

	/** Spec 4.3 row 16: the client ends the body early; the photo is free at once. */
	@Test
	void contentPut_shortBody_400() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);

		RawAnswer answer;
		try (RawPhotoUpload upload = announced(listingId, photoId)) {
			answer = upload.send(Arrays.copyOf(PHOTO, PHOTO.length / 2)).halfClose().answer(30_000);
		}

		assertCode(400, "MALFORMED_REQUEST", answer);
		assertEquals(List.of("body"), answer.fields(), answer.toString());
		assertNothingKept(photoId);
		assertReceived(uploaded(listingId, photoId));
	}

	/** S11-AC-5, spec 4.3 row 17: other bytes of the announced length never reach the store. */
	@Test
	void contentPut_digestMismatch_400NoObject() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);

		RawAnswer answer;
		try (RawPhotoUpload upload = announced(listingId, photoId)) {
			answer = upload.send(bytes(PHOTO.length, 12)).answer(30_000);
		}

		assertCode(400, "MALFORMED_REQUEST", answer);
		assertEquals(List.of("Content-Digest"), answer.fields(), answer.toString());
		assertEquals(List.of(), photoStore.transactionActivePerPut(), "the store was not asked");
		assertNothingKept(photoId);
	}

	/** S11-AC-11, spec 4.3 row 15: three uploads of one Sale run; the wait is until the first of them ends. */
	@Test
	void contentPut_fourthBody_429Bodies() throws Exception {
		String listingId = photoDraft().listingId();
		List<String> running = insertPhotos(listingId, 1, sale.userId(), "AWAITING_CONTENT", 3);
		claim(running.get(0), now().plus(15, ChronoUnit.MINUTES));
		claim(running.get(1), now().plus(5, ChronoUnit.MINUTES));
		claim(running.get(2), now().plus(15, ChronoUnit.MINUTES));
		String photoId = recorded(listingId);

		RawAnswer answer = refused(sale, listingId, photoId);

		assertClosed(429, "RATE_LIMITED", "bodies", answer);
		long wait = Long.parseLong(answer.header("retry-after"));
		assertTrue(wait > 60 && wait <= 5 * 60, "Retry-After " + wait);
		assertAwaitingUnclaimed(photoId);
	}

	/** S11-AC-11, spec 4.3 row 7: the instance's slots are taken; each is free again when its upload is answered. */
	@Test
	void contentPut_noSlot_503Busy() throws Exception {
		String listingId = photoDraft().listingId();
		List<String> photoIds = new ArrayList<>();
		for (int i = 0; i <= BODY_SLOTS; i++) {
			photoIds.add(recorded(listingId));
		}
		String fourth = photoIds.removeLast();
		List<PutGate> gates = new ArrayList<>();
		List<RawPhotoUpload> uploads = new ArrayList<>();
		try {
			for (String photoId : photoIds) {
				PutGate gate = photoStore.holdNextPut();
				uploads.add(sent(listingId, photoId));
				gate.awaitHeld();
				gates.add(gate);
			}

			RawAnswer busy = refused(sale, listingId, fourth);

			assertClosed(503, "MEDIA_SERVER_BUSY", busy);
			assertEquals("10", busy.header("retry-after"));
			assertAwaitingUnclaimed(fourth);
			gates.forEach(PutGate::release);
			for (RawPhotoUpload upload : uploads) {
				assertReceived(upload.answer(30_000));
			}
		} finally {
			for (RawPhotoUpload upload : uploads) {
				upload.close();
			}
		}
		assertReceived(uploaded(listingId, fourth));
	}

	/** Spec 4.3 row 18: the store is down; the same upload is taken once it answers again. */
	@Test
	void contentPut_storeDown_503Unavailable() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);
		photoStore.failNextPut();

		RawAnswer down = uploaded(listingId, photoId);

		assertCode(503, "MEDIA_STORE_UNAVAILABLE", down);
		assertEquals("10", down.header("retry-after"));
		assertNothingKept(photoId);
		assertReceived(uploaded(listingId, photoId));
	}

	/**
	 * S11-AC-2, S11-AC-3, S11-AC-8, spec 4.3 rows 19 to 21: what changed while the bytes came refuses the photo behind the
	 * lock; its object goes and it waits again.
	 */
	@Test
	void contentPut_commitRefused_objectDeleted() throws Exception {
		Drafting drafting = photoDraft();
		String listingId = drafting.listingId();

		String interior = recorded(listingId);
		assertRefusedAtCommit(409, "PHOTO_PERMISSION_OFF", listingId, interior,
				() -> setPhotoConsent(drafting.chain(), false, false));

		setPhotoConsent(drafting.chain(), true, true);
		String exterior = recorded(listingId, photoBodyWith("spaceLabel", "EXTERIOR"));
		assertRefusedAtCommit(409, "EXTERIOR_PERMISSION_OFF", listingId, exterior,
				() -> setPhotoConsent(drafting.chain(), true, false));

		String old = recorded(listingId);
		RawAnswer tooEarly = assertRefusedAtCommit(422, "PHOTO_DETAILS_REFUSED", listingId, old,
				() -> setCapturedOn(old, today().minusDays(61)));
		assertEquals(List.of("capturedOn.TOO_EARLY"), tooEarly.fields(), tooEarly.toString());

		String inArchived = recorded(listingId);
		assertRefusedAtCommit(409, "LISTING_ARCHIVED", listingId, inArchived, () -> archiveListing(listingId));
		assertEquals(List.of(), photoHistory(listingId));
	}

	/** What happens while an upload is held between its object and its commit. */
	private interface Cause {

		void happen() throws Exception;
	}

	private RawAnswer assertRefusedAtCommit(int status, String code, String listingId, String photoId, Cause cause)
			throws Exception {
		PutGate gate = photoStore.holdNextPut();
		RawAnswer answer;
		try (RawPhotoUpload upload = sent(listingId, photoId)) {
			gate.awaitHeld();
			assertEquals(1, storedKeys(photoId).size(), "the object is written before the commit");
			cause.happen();
			gate.release();
			answer = upload.answer(30_000);
		}
		assertCode(status, code, answer);
		assertNothingKept(photoId);
		return answer;
	}

	/** No object, no spooled body, and the photo waits for its bytes with no claim. */
	private void assertNothingKept(String photoId) {
		assertEquals(List.of(), storedKeys(photoId));
		assertEquals(List.of(), spooledBodies());
		assertAwaitingUnclaimed(photoId);
	}

	/** The answer to the head of an upload of {@link #PHOTO}; none in time when the server waits for the body. */
	private RawAnswer refused(TestUser caller, String listingId, String photoId) throws IOException {
		return refused(caller, listingId, photoId, PHOTO.length, digest(PHOTO));
	}

	private RawAnswer refused(TestUser caller, String listingId, String photoId, long length, String digest)
			throws IOException {
		try (RawPhotoUpload upload = openPhotoUpload(port(), caller, listingId, photoId, length, digest)) {
			return upload.answer(AT_ONCE);
		}
	}

	private RawAnswer refused(String listingId, String photoId, List<String> headers) throws IOException {
		try (RawPhotoUpload upload = openPhotoUpload(port(), sale, listingId, photoId, headers)) {
			return upload.answer(AT_ONCE);
		}
	}
}
