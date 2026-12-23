package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;

/**
 * The image read and the photo list while {@code app.listing.media.serving-enabled} is off, the stop for an incident
 * (listing-publish E06-S13 spec 4.2 row 2, 4.3, 5.6): a context of its own, since the switch is read at the start (plan
 * E06S13-P10). Needs Docker.
 */
@TestPropertySource(properties = "app.listing.media.serving-enabled=false")
class ListingPhotoServingOffApiPostgresTest extends ListingApiTestBase {

	@Override
	String phonePrefix() {
		return "0832";
	}

	/** After the role, before the ids and the variant's word are looked at. */
	@Test
	void content_servingOff_503BeforeTheIds() throws Exception {
		for (String path : List.of(ListingPhotoApiTestBase.imagePath(UNKNOWN, UNKNOWN, "full"),
				ListingPhotoApiTestBase.imagePath("not-an-id", UNKNOWN, "full"),
				ListingPhotoApiTestBase.imagePath(UNKNOWN, "not-an-id", "full"),
				ListingPhotoApiTestBase.imagePath(UNKNOWN, UNKNOWN, "original"))) {
			Result answer = api.get(sale, path);

			assertCode(503, "MEDIA_SERVING_DISABLED", answer);
			assertEquals("60", answer.header("Retry-After"));
			assertEquals(0, answer.body().path("errors").size(), answer.rawBody());
			assertCode(403, "FORBIDDEN", api.get(customer, path));
		}
	}

	/** The list itself goes on; it tells the page to ask for no image. */
	@Test
	void photoList_servingOff_servingEnabledFalse() throws Exception {
		String listingId = newListing(sale, inEffect().agreementId());

		Result answer = api.get(sale, ListingPhotoApiTestBase.photosPath(listingId, "1"));

		assertEquals(200, answer.status(), answer.rawBody());
		JsonNode servingEnabled = answer.body().path("servingEnabled");
		assertTrue(servingEnabled.isBoolean() && !servingEnabled.asBoolean(), answer.rawBody());
	}
}
