package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.property.ListingRevisionApiTestBase.Drafting;

/**
 * What the photo operations say while the unit may not be advertised at all, and while only its photo consent is off
 * (listing-publish US-3 AC-1, E-7; E06-S13 spec 4.3, 4.5; S13-AC-16; SV-388): the Sale is sent to the right that is
 * missing. Needs Docker.
 */
class ListingPhotoAdvertisingRightApiPostgresTest extends ListingPhotoApiTestBase {

	@Override
	String phonePrefix() {
		return "0854";
	}

	/** S13-AC-16: a co-owner who gave no authority stops the whole right; the bytes that came meanwhile go. */
	@Test
	void createClaimCommit_rightOff_advertisingRightOff() throws Exception {
		Drafting drafting = photoDraft();
		String listingId = drafting.listingId();
		String photoId = recorded(listingId);

		PutGate gate = photoStore.holdNextPut();
		RawAnswer commit;
		try (RawPhotoUpload upload = sent(listingId, photoId)) {
			gate.awaitHeld();
			assertEquals(1, storedKeys(photoId).size(), "the object is written before the commit");
			coOwnerOf(drafting.chain());
			gate.release();
			commit = upload.answer(30_000);
		}
		assertCode(409, "ADVERTISING_RIGHT_OFF", commit);
		assertEquals(List.of(), storedKeys(photoId));
		assertAwaitingUnclaimed(photoId);

		assertClosed(409, "ADVERTISING_RIGHT_OFF", refusedClaim(listingId, photoId));
		assertAwaitingUnclaimed(photoId);

		assertCode(409, "ADVERTISING_RIGHT_OFF", createPhoto(sale, listingId, "1", photoBody(sale.userId(), PHOTO)));
		assertEquals(1, photoCount(listingId));
		assertEquals(List.of(), photoHistory(listingId));
	}

	/** SV-388 item 3: the old code stays for what it says: advertising goes on, only photos are not allowed. */
	@Test
	void create_consentOffOnly_photoPermissionOff() throws Exception {
		Drafting drafting = photoDraft();
		String listingId = drafting.listingId();
		String photoId = recorded(listingId);
		setPhotoConsent(drafting.chain(), false, false);

		assertCode(409, "PHOTO_PERMISSION_OFF", createPhoto(sale, listingId, "1", photoBody(sale.userId(), PHOTO)));
		assertClosed(409, "PHOTO_PERMISSION_OFF", refusedClaim(listingId, photoId));
		assertEquals(1, photoCount(listingId));
	}

	/** A client that sends more than the contract asks is served; what it sent beside it is not answered. */
	@Test
	void create_unknownProperty_ignored() throws Exception {
		String listingId = photoDraft().listingId();
		Map<String, Object> body = photoBody(sale.userId(), PHOTO);
		body.put("roomNumber", "A-12");

		Result answer = createPhoto(sale, listingId, "1", body);

		assertEquals(201, answer.status(), answer.rawBody());
		assertEquals(false, answer.body().has("roomNumber"), answer.rawBody());
		assertEquals(1, photoCount(listingId));
	}

	/** Spec 4.3: the list tells the two apart too, so a page can say which right is missing. */
	@Test
	void photoList_rightOff_advertisingAllowedFalse() throws Exception {
		Drafting drafting = photoDraft();
		assertConsent(true, false, true, true, drafting.listingId());

		setPhotoConsent(drafting.chain(), false, false);
		assertConsent(false, false, true, false, drafting.listingId());

		setPhotoConsent(drafting.chain(), true, true);
		coOwnerOf(drafting.chain());
		assertConsent(false, false, false, false, drafting.listingId());
	}

	/** The answer to the head of the assigned Sale's upload, whose body is never sent. */
	private RawAnswer refusedClaim(String listingId, String photoId) throws Exception {
		try (RawPhotoUpload upload = announced(listingId, photoId)) {
			return upload.answer(10_000);
		}
	}

	private void assertConsent(boolean interior, boolean exterior, boolean advertisingAllowed, boolean mayUpload,
			String listingId) throws Exception {
		Result answer = readPhotos(sale, listingId, "1");
		assertEquals(200, answer.status(), answer.rawBody());
		assertEquals(api.json().valueToTree(Map.of("interior", interior, "exterior", exterior, "advertisingAllowed",
				advertisingAllowed)), answer.body().path("consent"), answer.rawBody());
		assertEquals(mayUpload, answer.body().path("mayUpload").asBoolean(), answer.rawBody());
	}
}
