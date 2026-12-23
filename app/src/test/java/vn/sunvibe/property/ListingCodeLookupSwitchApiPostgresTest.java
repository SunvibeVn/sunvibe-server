package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import tools.jackson.databind.JsonNode;

/**
 * The code lookup with the public slice switched off on PostgreSQL (listing-detail E07-S15b spec 3.2, ST-4): the lookup
 * reads neither switch, so a manager still finds a live listing visible. The annotations of
 * {@link ListingReportSwitchApiPostgresTest}, so its context is reused. Needs Docker.
 */
@TestPropertySource(properties = "app.listing.public-read.enabled=false")
class ListingCodeLookupSwitchApiPostgresTest extends ListingStopApiTestBase {

	@Override
	String phonePrefix() {
		return "0897";
	}

	@Test
	void getCodeLookup_publicReadOff_foundVisible() throws Exception {
		String listingId = liveListing().listingId();

		JsonNode body = ok(api.get(manager, LISTINGS + "/code-lookup?code="
				+ URLEncoder.encode(publicCodeOf(listingId), StandardCharsets.UTF_8))).body();

		assertAll(
				() -> assertEquals("FOUND", body.path("outcome").asString(), body.toString()),
				() -> assertEquals(listingId, body.path("listing").path("listingId").asString()),
				() -> assertTrue(body.path("listing").path("visible").asBoolean(), body.toString()));
	}
}
