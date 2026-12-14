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
 * The report with the public slice switched off on PostgreSQL (listing-detail BR-14, E-18; E07-S2 spec 3.4, RP-10;
 * E07-S3 spec E07S3-D1): a report of a live listing, valid or with a field that breaks its rule, answers the same 202 as
 * an unknown code and stores nothing, since the route reads no request. A context of its own, with the limiter off as
 * its base sets it. Needs Docker.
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

	/** E07S3-D1: the content is not read: a contact without a consent answers the same 202 and stores nothing. */
	@Test
	void submit_switchOffInvalid_sameAcceptedNoRow() throws Exception {
		String listingId = liveListing().listingId();
		Result unknown = submit(body(UNKNOWN_CODE, "SUSPECTED_SCAM"));
		Map<String, Object> body = body(publicCodeOf(listingId), "SUSPECTED_SCAM");
		body.put("contact", "0905123456");

		Result answer = submit(body);

		assertAll(
				() -> assertEquals(202, answer.status(), answer.rawBody()),
				() -> assertEquals(unknown.rawBody(), answer.rawBody()),
				() -> assertEquals("no-store", answer.header("Cache-Control")),
				() -> assertEquals(0, count("select count(*) from listing_reports where listing_id = ?", listingId)));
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
