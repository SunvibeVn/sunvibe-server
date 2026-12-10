package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;

/**
 * The report with the public slice switched off on PostgreSQL (listing-detail BR-14, E-18; E07-S2 spec 3.4, E07S2-D1;
 * RP-10): a valid report of a live listing answers the same 202 as an unknown code and stores nothing, and the content is
 * still checked first, so an invalid one answers its 400. A context of its own, with the limiter off as its base sets
 * it. Needs Docker.
 */
@TestPropertySource(properties = "app.listing.public-read.enabled=false")
class ListingReportSwitchApiPostgresTest extends ListingStopApiTestBase {

	private static final String REPORTS = "/api/v1/public/listing-reports";
	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Override
	String phonePrefix() {
		return "0865";
	}

	@Test
	void submit_switchOffLiveListing_sameAcceptedNoRow() throws Exception {
		String listingId = liveListing().listingId();
		Result unknown = submit(body(UNKNOWN_CODE, "SUSPECTED_SCAM"));

		Result answer = submit(body(publicCodeOf(listingId), "SUSPECTED_SCAM"));

		assertAll(
				() -> assertEquals(202, answer.status(), answer.rawBody()),
				() -> assertEquals(unknown.rawBody(), answer.rawBody()),
				() -> assertEquals("no-store", answer.header("Cache-Control")),
				() -> assertEquals(0, count("select count(*) from listing_reports where listing_id = ?", listingId)));
	}

	/** E07S2-D1: the content is checked before the switch: a contact without a consent answers 400 {@code consent}. */
	@Test
	void submit_switchOffInvalid_validationFailed() throws Exception {
		String listingId = liveListing().listingId();
		Map<String, Object> body = body(publicCodeOf(listingId), "SUSPECTED_SCAM");
		body.put("contact", "0905123456");

		Result answer = submit(body);

		assertValidation(answer, "consent", null);
		assertEquals(0, count("select count(*) from listing_reports where listing_id = ?", listingId));
	}

	private Result submit(Map<String, Object> body) throws Exception {
		return api.send(HttpRequest.newBuilder(api.ipv4Uri(REPORTS))
				.timeout(Duration.ofSeconds(30))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body), StandardCharsets.UTF_8))
				.build());
	}

	private static Map<String, Object> body(String code, String category) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("listingCode", code);
		body.put("category", category);
		return body;
	}
}
