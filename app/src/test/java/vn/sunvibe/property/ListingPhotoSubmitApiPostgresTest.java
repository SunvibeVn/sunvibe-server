package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;

/**
 * A submission and the photos of its Draft over HTTP (listing-publish US-2 AC-4, BR-2, BR-5; E06-S11 spec 3.4;
 * S11-AC-7, S11-AC-17; E06-S13 spec 3.3, S13-AC-3): live photos need a cover and must all be READY, an expired or removed
 * one asks for nothing; a caption's broken rule follows those entries and is never quoted; the Draft's read lists the
 * same problems. Needs Docker.
 */
class ListingPhotoSubmitApiPostgresTest extends ListingPhotoApiTestBase {

	/** What a caption may not hold; the create refuses it, so a test writes it into the row. */
	private static final String BROKEN_CAPTION = "Gọi 0905.123.456";

	@Override
	String phonePrefix() {
		return "0869";
	}

	/** S11-AC-17: nothing is submitted, the data version stays, no history row. */
	@Test
	void submit_receivedPhoto_422CoverStaysDraft() throws Exception {
		String listingId = completeDraftListing();
		insertPhotos(listingId, 1, sale.userId(), "RECEIVED", 2);
		long version = dataVersion(listingId);

		Result refused = submit(listingId);

		assertCode(422, "REVISION_NOT_SUBMITTABLE", refused);
		assertEntries(List.of("photoCover.REQUIRED", "photoFile.NOT_READY"), refused);
		assertStillDraft(listingId, version);
	}

	/** S11-AC-17: a photo whose bytes may still come counts too. */
	@Test
	void submit_liveAwaitingPhoto_422Cover() throws Exception {
		String listingId = completeDraftListing();
		recorded(listingId);
		long version = dataVersion(listingId);

		Result refused = submit(listingId);

		assertCode(422, "REVISION_NOT_SUBMITTABLE", refused);
		assertEntries(List.of("photoCover.REQUIRED", "photoFile.NOT_READY"), refused);
		assertStillDraft(listingId, version);
	}

	/** S11-AC-17: a photo whose time is over and one taken out of the Draft do not count. */
	@Test
	void submit_expiredOrRemovedPhoto_notBlocking() throws Exception {
		String listingId = completeDraftListing();
		expire(recorded(listingId));
		String removed = insertPhotos(listingId, 1, sale.userId(), "RECEIVED", 1).getFirst();
		assertEquals(204, removePhoto(sale, listingId, "1", removed).status());

		assertSubmits(listingId);
	}

	/** S11-AC-7: the caption's rule after the cover, once, and nowhere its text. */
	@Test
	void submit_brokenCaptionBySql_captionEntryAfterCover() throws Exception {
		String listingId = completeDraftListing();
		insertPhotos(listingId, 1, sale.userId(), "RECEIVED", 2).forEach(photo -> setCaption(photo, BROKEN_CAPTION));

		Result refused = submit(listingId);

		assertCode(422, "REVISION_NOT_SUBMITTABLE", refused);
		assertEntries(List.of("photoCover.REQUIRED", "photoFile.NOT_READY", "photoCaption.PHONE_NUMBER"), refused);
		assertFalse(refused.rawBody().contains("0905"), refused.rawBody());
	}

	/** S11-AC-7, S11-AC-17: the Draft's read shows what its submission would answer. */
	@Test
	void revisionRead_draft_sameProblems() throws Exception {
		String listingId = completeDraftListing();
		assertEquals(List.of(), problemsOf(listingId));
		String photoId = insertPhotos(listingId, 1, sale.userId(), "RECEIVED", 1).getFirst();
		setCaption(photoId, BROKEN_CAPTION);

		assertEquals(List.of("photo_cover.REQUIRED", "photo_file.NOT_READY", "photo_caption.PHONE_NUMBER"),
				problemsOf(listingId));

		assertEquals(204, removePhoto(sale, listingId, "1", photoId).status());
		assertEquals(List.of(), problemsOf(listingId));
	}

	/** S11-AC-17: a Draft whose photos were all removed submits as one that never had any. */
	@Test
	void submit_afterRemovingEveryPhoto_submits() throws Exception {
		String listingId = completeDraftListing();
		String received = recorded(listingId);
		assertReceived(uploaded(listingId, received));
		String awaiting = recorded(listingId);
		assertCode(422, "REVISION_NOT_SUBMITTABLE", submit(listingId));
		for (String photoId : List.of(received, awaiting)) {
			assertEquals(204, removePhoto(sale, listingId, "1", photoId).status());
		}

		assertSubmits(listingId);
	}

	/** S13-AC-3: a photo in each status, first without and then with the cover on it; only READY with a cover passes. */
	@Test
	void submit_eachPhotoStatus_withAndWithoutCover() throws Exception {
		String listingId = completeDraftListing();
		for (String status : List.of("AWAITING_CONTENT", "RECEIVED", "REJECTED", "FAILED")) {
			String photoId = photoIn(listingId, status);
			long version = dataVersion(listingId);

			assertRefused(listingId, List.of("photoCover.REQUIRED", "photoFile.NOT_READY"), version, status);
			chooseCover(listingId, 1, photoId);
			assertRefused(listingId, List.of("photoFile.NOT_READY"), version, status);

			assertEquals(204, removePhoto(sale, listingId, "1", photoId).status(), status);
		}
		String ready = readyPhoto(listingId);

		assertRefused(listingId, List.of("photoCover.REQUIRED"), dataVersion(listingId), "READY");
		chooseCover(listingId, 1, ready);
		assertSubmits(listingId);
	}

	/** S13-AC-3, listing-publish US-2 AC-4: two ready photos, one of them the cover. */
	@Test
	void submit_readyWithCover_pending() throws Exception {
		String listingId = completeDraftListing();
		readyPhoto(listingId);
		chooseCover(listingId, 1, readyPhoto(listingId));

		assertEquals(List.of(), problemsOf(listingId));
		assertSubmits(listingId);
	}

	/** S13-AC-3, LP-15: photos are optional, so a Draft without any is asked for no cover and no file. */
	@Test
	void submit_noPhoto_nothingAsked() throws Exception {
		String listingId = completeDraftListing();

		assertEquals(List.of(), problemsOf(listingId));
		assertSubmits(listingId);
	}

	/** A photo of revision 1 in that status, as its upload or its processing left it. */
	private String photoIn(String listingId, String status) {
		return switch (status) {
			case "REJECTED" -> finishedPhoto(listingId, status, "UNREADABLE");
			case "FAILED" -> finishedPhoto(listingId, status, null);
			default -> insertPhotos(listingId, 1, sale.userId(), status, 1).getFirst();
		};
	}

	private void assertRefused(String listingId, List<String> entries, long version, String status) throws Exception {
		Result refused = submit(listingId);
		assertCode(422, "REVISION_NOT_SUBMITTABLE", refused);
		assertEquals(entries, ListingRevisionApiTestBase.fields(refused), status + " " + refused.rawBody());
		assertStillDraft(listingId, version);
	}

	private String completeDraftListing() throws Exception {
		String listingId = photoDraft().listingId();
		completeDraft(listingId);
		return listingId;
	}

	private void assertSubmits(String listingId) throws Exception {
		Result submitted = submit(listingId);
		assertEquals(200, submitted.status(), submitted.rawBody());
		assertEquals("PENDING_REVIEW", submitted.body().path("status").asString());
	}

	private void assertStillDraft(String listingId, long version) {
		assertEquals("DRAFT", jdbc.queryForObject("select status from listing_revisions where listing_id = ?", String.class,
				listingId));
		assertEquals(version, dataVersion(listingId));
		assertEquals(0, count("select count(*) from listing_history where listing_id = ? and action = 'REVISION_SUBMITTED'",
				listingId));
	}

	private List<String> problemsOf(String listingId) throws Exception {
		Result revision = api.get(sale, LISTINGS + "/" + listingId + "/revisions/1");
		assertEquals(200, revision.status(), revision.rawBody());
		return ListingRevisionApiTestBase.problems(revision.body());
	}
}
