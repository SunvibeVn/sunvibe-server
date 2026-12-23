package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;
import vn.sunvibe.property.ListingRevisionApiTestBase.Drafting;
import vn.sunvibe.survey.MediaIntakeFixture;
import vn.sunvibe.survey.core.domain.model.media.PauseReason;

/**
 * What a paused intake of listing photos refuses and what goes on (ADR-013 decision 2; listing-publish E06-S13 spec 3.7,
 * 4.3, 4.5; S13-AC-13, S13-AC-15), over HTTP on PostgreSQL: a new photo, the start of its upload and the end of one on
 * its way, and nothing else; survey's own pause is not listing's. Needs Docker.
 */
class ListingPhotoIntakePausedApiPostgresTest extends ListingPhotoApiTestBase {

	@Override
	String phonePrefix() {
		return "0858";
	}

	/** Spec 4.5: right after the replay, so before the permission, which is off here too. */
	@Test
	void create_paused_503RetryAfterSixty() throws Exception {
		Drafting drafting = photoDraft();
		String listingId = drafting.listingId();
		pause();
		setPhotoConsent(drafting.chain(), false, false);

		Result refused = createPhoto(sale, listingId, "1", photoBody(sale.userId(), PHOTO));

		assertCode(503, "MEDIA_INTAKE_PAUSED", refused);
		assertEquals("Photo uploads are paused. Try again later.", refused.body().path("message").asString());
		assertEquals(0, refused.body().path("errors").size(), refused.rawBody());
		assertEquals("60", refused.header("Retry-After"));
		assertEquals(0, photoCount(listingId));
	}

	/** A lost answer is given again: the photo is recorded, and its upload waits for the intake. */
	@Test
	void createReplay_paused_200() throws Exception {
		String listingId = photoDraft().listingId();
		Map<String, Object> body = photoBody(sale.userId(), PHOTO);
		String photoId = recorded(listingId, body);
		pause();

		Result again = createPhoto(sale, listingId, "1", body);

		assertEquals(200, again.status(), again.rawBody());
		assertEquals(photoId, again.body().path("photoId").asString());
		assertEquals(1, photoCount(listingId));
	}

	/** Spec 4.5: after the photo's own state, before a byte is read. */
	@Test
	void contentPut_paused_503NoBytesStored() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);
		String received = insertPhotos(listingId, 1, sale.userId(), "RECEIVED", 1).getFirst();
		String expired = recorded(listingId);
		expire(expired);
		pause();

		RawAnswer refused = refusedClaim(listingId, photoId);

		assertClosed(503, "MEDIA_INTAKE_PAUSED", refused);
		assertEquals("60", refused.header("retry-after"));
		assertEquals(List.of(), photoStore.transactionActivePerPut(), "the store was not asked");
		assertEquals(List.of(), storedKeys(photoId));
		assertAwaitingUnclaimed(photoId);
		assertClosed(409, "MEDIA_CONTENT_ALREADY_RECEIVED", refusedClaim(listingId, received));
		assertClosed(409, "MEDIA_UPLOAD_EXPIRED", refusedClaim(listingId, expired));
	}

	/** Spec 3.7: the pause came while the bytes did; the object goes and the photo waits for another try. */
	@Test
	void contentPut_pausedBeforeCommit_503ObjectGone() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);
		PutGate gate = photoStore.holdNextPut();
		RawAnswer refused;
		try (RawPhotoUpload upload = sent(listingId, photoId)) {
			gate.awaitHeld();
			assertEquals(1, storedKeys(photoId).size(), "the object is written before the commit");
			pause();
			gate.release();
			refused = upload.answer(30_000);
		}

		assertCode(503, "MEDIA_INTAKE_PAUSED", refused);
		assertEquals("60", refused.header("retry-after"));
		assertEquals(List.of(), storedKeys(photoId));
		assertAwaitingUnclaimed(photoId);
		assertEquals(List.of(), photoHistory(listingId));

		ListingPhotoHealthFixture.open(jdbc);
		assertReceived(uploaded(listingId, photoId));
	}

	/** S13-AC-13: a Sale goes on with the photos there are. */
	@Test
	void otherCommands_paused_work() throws Exception {
		String listingId = photoDraft().listingId();
		String first = readyPhoto(listingId);
		String second = readyPhoto(listingId);
		String third = readyPhoto(listingId);
		completeDraft(listingId);
		pause();

		assertEquals(List.of(first, second, third), shownPhotos(listingId));
		assertEquals(204, removePhoto(sale, listingId, "1", second).status());
		arranged(listingId, List.of(third, first), third);
		assertEquals(List.of(third + " cover", first), shownPhotos(listingId));
		Result submitted = submit(listingId);
		assertEquals(200, submitted.status(), submitted.rawBody());
		assertEquals("PENDING_REVIEW", submitted.body().path("status").asString());
	}

	@Test
	void photoList_paused_intakePausedNoMayUpload() throws Exception {
		String listingId = photoDraft().listingId();
		assertUploads(true, false, listingId);

		pause();

		assertUploads(false, true, listingId);
	}

	/** Spec 3.7: without a sweep that came to its end for ten minutes nobody knows that the chain works. */
	@Test
	void photoList_sweepTooOld_intakePaused() throws Exception {
		String listingId = photoDraft().listingId();

		jdbc.update("update listing_media_health set last_sweep_ok_at = ? where id = 1",
				Timestamp.from(now().minus(11, ChronoUnit.MINUTES)));

		assertUploads(false, true, listingId);
		assertCode(503, "MEDIA_INTAKE_PAUSED", createPhoto(sale, listingId, "1", photoBody(sale.userId(), PHOTO)));
	}

	/** S13-AC-15, ADR-013 decision 2: the other direction is held by survey's own class. */
	@Test
	void upload_surveyPaused_listingAccepts() throws Exception {
		String listingId = photoDraft().listingId();
		MediaIntakeFixture.pause(jdbc, PauseReason.STORE);
		try {
			assertUploads(true, false, listingId);
			assertReceived(uploaded(listingId, recorded(listingId)));
		} finally {
			MediaIntakeFixture.reset(jdbc);
		}
	}

	private void pause() {
		ListingPhotoHealthFixture.pause(jdbc, PhotoPauseReason.SCANNER);
	}

	/** The answer to the head of the assigned Sale's upload, whose body is never sent. */
	private RawAnswer refusedClaim(String listingId, String photoId) throws Exception {
		try (RawPhotoUpload upload = announced(listingId, photoId)) {
			return upload.answer(10_000);
		}
	}

	private void assertUploads(boolean mayUpload, boolean intakePaused, String listingId) throws Exception {
		Result answer = readPhotos(sale, listingId, "1");
		assertEquals(200, answer.status(), answer.rawBody());
		JsonNode body = answer.body();
		assertEquals(mayUpload + " " + intakePaused,
				body.path("mayUpload").asBoolean() + " " + body.path("intakePaused").asBoolean(), answer.rawBody());
	}
}
