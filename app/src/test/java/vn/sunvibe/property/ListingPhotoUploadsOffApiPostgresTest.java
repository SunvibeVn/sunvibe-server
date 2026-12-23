package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.property.ListingPhotoApiTestBase.RawAnswer;
import vn.sunvibe.property.ListingPhotoApiTestBase.RawPhotoUpload;

/**
 * The photo operations while uploads are off, as {@code application.yml} leaves them (listing-publish E06-S11 spec 4.2
 * row 5, 4.3 row 6, 4.5; S11-AC-12; plan E06S11-P12): the create and the upload answer it before they look at an id, and
 * the read says the Sale may add none. The context is that of {@link ListingApiTestBase}; the request helpers are
 * {@link ListingPhotoApiTestBase}'s. Needs Docker.
 */
class ListingPhotoUploadsOffApiPostgresTest extends ListingApiTestBase {

	@Override
	String phonePrefix() {
		return "0898";
	}

	/** A paused intake would refuse too; here the switch alone does (E06-S13 spec 9.3 edit 7). */
	@BeforeEach
	void openPhotoIntake() {
		ListingPhotoHealthFixture.open(jdbc);
	}

	@Test
	void create_uploadsOff_409Disabled() throws Exception {
		Result answer = api.post(sale, ListingPhotoApiTestBase.photosPath(UNKNOWN, "1"),
				ListingPhotoApiTestBase.photoBody(sale.userId(), ListingPhotoApiTestBase.PHOTO));

		assertCode(409, "MEDIA_UPLOAD_DISABLED", answer);
	}

	@Test
	void contentPut_uploadsOff_409DisabledClosed() throws Exception {
		byte[] photo = ListingPhotoApiTestBase.PHOTO;
		RawAnswer answer;
		try (RawPhotoUpload upload = ListingPhotoApiTestBase.openPhotoUpload(api.uri("/").getPort(), sale, UNKNOWN,
				UNKNOWN, photo.length, ListingPhotoApiTestBase.digest(photo))) {
			answer = upload.answer(10_000);
		}

		ListingPhotoApiTestBase.assertClosed(409, "MEDIA_UPLOAD_DISABLED", answer);
	}

	/** The Draft, its consent and its places would all allow it. */
	@Test
	void read_uploadsOff_mayUploadFalse() throws Exception {
		String listingId = newListing(sale, inEffect().agreementId());

		Result answer = api.get(sale, ListingPhotoApiTestBase.photosPath(listingId, "1"));

		assertEquals(200, answer.status(), answer.rawBody());
		assertTrue(answer.body().path("consent").path("interior").asBoolean(), answer.rawBody());
		assertEquals(0, answer.body().path("photos").size(), answer.rawBody());
		assertFalse(answer.body().path("mayUpload").asBoolean(true), answer.rawBody());
	}
}
