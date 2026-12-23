package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.media.common.VariantKind;

/**
 * The mark "not used again" of a photo that broke the photo rules (listing-publish BR-5, LP-20; E06-S13 spec 3.5, 4.4,
 * 4.5, 5.4; S13-AC-5, S13-AC-6), over HTTP on PostgreSQL: the assigned Sale sets it with a removal, and from then on the
 * same bytes, as the received file or as a processed copy, are refused before the upload and when they came. Needs Docker.
 */
class ListingPhotoRemovalMarkApiPostgresTest extends ListingPhotoApiTestBase {

	private static final String NOT_REUSABLE = "This file belongs to a photo that may not be used again.";

	@Override
	String phonePrefix() {
		return "0853";
	}

	@Test
	void remove_breaksRules_markedOnceFirstMarkStays() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = readyPhoto(listingId);
		String markedBefore = readyPhoto(listingId);
		bar(markedBefore, reviewer.userId());
		Map<String, Object> firstMark = photoRow(markedBefore);

		assertEquals(204, removePhoto(listingId, photoId, "?breaksRules=true").status());
		assertEquals(204, removePhoto(listingId, markedBefore, "?breaksRules=true").status());

		Map<String, Object> marked = photoRow(photoId);
		assertEquals(sale.userId(), marked.get("barred_by"));
		assertEquals(membershipRow(photoId).get("removed_at"), marked.get("barred_at"));
		assertNotNull(marked.get("barred_at"));
		assertEquals(firstMark, photoRow(markedBefore));
		assertEquals(List.of(), shownPhotos(listingId));
		String removed = "PHOTO_REMOVED 1 " + sale.userId();
		assertEquals(List.of(removed, removed), photoHistory(listingId));
	}

	/** Spec 4.4: no bytes arrived, so there is nothing to refuse later; the photo goes as it does today. */
	@Test
	void remove_breaksRulesAwaitingContent_removedNotMarked() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);

		assertEquals(204, removePhoto(listingId, photoId, "?breaksRules=true").status());

		assertNotMarked(photoId);
		assertNotNull(membershipRow(photoId).get("removed_at"));
		assertEquals(201, createPhoto(sale, listingId, "1", photoBody(sale.userId(), PHOTO)).status());
	}

	/** Spec 4.4: Spring's own boolean would take the first four. */
	@Test
	void remove_malformedBreaksRules_400NothingRemoved() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = readyPhoto(listingId);

		for (String query : List.of("yes", "on", "1", "TRUE", "maybe", "", "true&breaksRules=false")) {
			assertValidation(removePhoto(listingId, photoId, "?breaksRules=" + query), "breaksRules", null);
		}

		assertEquals(List.of(photoId), shownPhotos(listingId));
		assertNotMarked(photoId);
		assertEquals(List.of(), photoHistory(listingId));
	}

	@Test
	void remove_breaksRulesAbsentOrFalse_notMarked() throws Exception {
		String listingId = photoDraft().listingId();

		for (String query : List.of("", "?breaksRules=false")) {
			String photoId = readyPhoto(listingId);
			assertEquals(204, removePhoto(listingId, photoId, query).status());
			assertNotMarked(photoId);
			assertNotNull(membershipRow(photoId).get("removed_at"));
		}
	}

	/** S13-AC-6: whichever listing of the property holds the marked photo; its processed copies count as its bytes. */
	@Test
	void create_markedBytes_notReusableInEachListingOfProperty() throws Exception {
		ListingRevisionApiTestBase.Drafting draft = photoDraft();
		String listingId = draft.listingId();

		for (String holder : List.of(listingId, otherListingOfProperty(draft.chain()))) {
			String marked = readyPhoto(holder);
			List<byte[]> files = List.of(PHOTO, variantBytes(marked, VariantKind.FULL),
					variantBytes(marked, VariantKind.PREVIEW), variantBytes(marked, VariantKind.THUMBNAIL));
			bar(marked, reviewer.userId());
			for (byte[] file : files) {
				Result refused = createPhoto(sale, listingId, "1", photoBody(sale.userId(), file));
				assertCode(409, "PHOTO_NOT_REUSABLE", refused);
				assertEquals(NOT_REUSABLE, refused.body().path("message").asString());
				assertEquals(0, refused.body().path("errors").size(), refused.rawBody());
			}
			jdbc.update("delete from listing_photos where id = ?", marked);
			assertEquals(201, createPhoto(sale, listingId, "1", photoBody(sale.userId(), PHOTO)).status());
		}
	}

	/** S13-AC-6: the mark came while the bytes were on their way; the object goes, the photo waits again. */
	@Test
	void commit_markedMeanwhile_notReusable() throws Exception {
		ListingRevisionApiTestBase.Drafting draft = photoDraft();
		String listingId = draft.listingId();
		String twin = insertPhotos(otherListingOfProperty(draft.chain()), 1, sale.userId(), "RECEIVED", 1).getFirst();
		String photoId = recorded(listingId);
		PutGate gate = photoStore.holdNextPut();
		RawAnswer answer;
		try (RawPhotoUpload upload = sent(listingId, photoId)) {
			gate.awaitHeld();
			assertEquals(1, storedKeys(photoId).size(), "the object is written before the commit");
			bar(twin, reviewer.userId());
			gate.release();
			answer = upload.answer(30_000);
		}

		assertCode(409, "PHOTO_NOT_REUSABLE", answer);
		assertEquals(List.of(), storedKeys(photoId));
		assertAwaitingUnclaimed(photoId);
		assertEquals(List.of(), photoHistory(listingId));
	}

	/** S13-AC-6, spec 5.2: elsewhere the older refusal answers, so nobody learns of a mark outside their property. */
	@Test
	void create_markedBytesOtherProperty_sameAsOtherProperty() throws Exception {
		bar(readyPhoto(photoDraft().listingId()), reviewer.userId());

		assertCode(409, "PHOTO_SAME_AS_OTHER_PROPERTY",
				createPhoto(sale, photoDraft().listingId(), "1", photoBody(sale.userId(), PHOTO)));
	}

	/** The removal from revision 1 by the assigned Sale with this query, which may be empty. */
	private Result removePhoto(String listingId, String photoId, String query) throws Exception {
		return api.delete(sale, photosPath(listingId, "1") + "/" + photoId + query);
	}

	private void assertNotMarked(String photoId) {
		Map<String, Object> row = photoRow(photoId);
		assertNull(row.get("barred_at"));
		assertNull(row.get("barred_by"));
	}
}
