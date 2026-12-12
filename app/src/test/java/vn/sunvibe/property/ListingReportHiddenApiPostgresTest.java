package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;

/**
 * The hidden report route on PostgreSQL (listing-detail US-8 AC-2, BR-11, E-7, E-18; E07-S3 spec E07S3-D1, D3; SV-359
 * item 1). The test profile turns the public switch on, and still a live listing's code, a paused one's, an unknown code
 * and a malformed code, each sent with a valid body and with a body without a category, answer the same 202 with the same
 * body, {@code no-store} and the same header names; no report row is stored; no captured output line holds any of the
 * codes. The context of the stop API tests. Needs Docker.
 */
@ExtendWith(OutputCaptureExtension.class)
class ListingReportHiddenApiPostgresTest extends ListingStopApiTestBase {

	private static final String REPORTS = "/api/v1/public/listing-reports";
	private static final String MALFORMED_CODE = "td-abc";
	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Override
	String phonePrefix() {
		return "0867";
	}

	@Test
	void submit_liveListingPausedUnknownMalformed_sameAnswer() throws Exception {
		Map<String, String> codes = codes();
		Result reference = submit(body(UNKNOWN_CODE, "WRONG_INFORMATION"));
		List<String> expected = new ArrayList<>();
		List<String> seen = new ArrayList<>();

		for (Map.Entry<String, String> code : codes.entrySet()) {
			for (String category : new String[] {"WRONG_INFORMATION", null}) {
				String label = code.getKey() + (category == null ? " without a category" : " valid");
				Result answer = submit(body(code.getValue(), category));
				expected.add(label + ": 202 no-store {\"companyChannel\":null} " + headerNames(reference));
				seen.add(label + ": " + answer.status() + " " + answer.header("Cache-Control") + " "
						+ answer.response().body() + " " + headerNames(answer));
			}
		}

		assertEquals(expected, seen);
	}

	@Test
	void submit_anyCode_noRowStored() throws Exception {
		Map<String, String> codes = codes();
		int before = count("select count(*) from listing_reports");

		sendEach(codes);

		assertEquals(before, count("select count(*) from listing_reports"));
	}

	/** Listing BR-13: the route logs nothing a caller sent, and no code in particular. */
	@Test
	void submit_anyCode_codeNeverLogged(CapturedOutput output) throws Exception {
		Map<String, String> codes = codes();

		sendEach(codes);

		String logged = output.getAll();
		for (Map.Entry<String, String> code : codes.entrySet()) {
			assertFalse(logged.contains(code.getValue()), "a log line holds the " + code.getKey() + " code");
		}
	}

	/** The four codes by name: a live listing's, a paused listing's, a well-formed unknown one and a malformed one. */
	private Map<String, String> codes() throws Exception {
		Map<String, String> codes = new LinkedHashMap<>();
		codes.put("live", publicCodeOf(liveListing().listingId()));
		codes.put("paused", publicCodeOf(paused().listingId()));
		codes.put("unknown", UNKNOWN_CODE);
		codes.put("malformed", MALFORMED_CODE);
		return codes;
	}

	/** Each code sent once with a valid body, then once without a category. */
	private void sendEach(Map<String, String> codes) throws Exception {
		for (String code : codes.values()) {
			submit(body(code, "WRONG_INFORMATION"));
			submit(body(code, null));
		}
	}

	private Result submit(Map<String, Object> body) throws Exception {
		return api.send(HttpRequest.newBuilder(api.ipv4Uri(REPORTS))
				.timeout(Duration.ofSeconds(30))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body), StandardCharsets.UTF_8))
				.build());
	}

	/** A report body of the code; the category left out when null. */
	private static Map<String, Object> body(String code, String categoryOrNull) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("listingCode", code);
		if (categoryOrNull != null) {
			body.put("category", categoryOrNull);
		}
		return body;
	}

	private static Set<String> headerNames(Result answer) {
		Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		names.addAll(answer.response().headers().map().keySet());
		return names;
	}
}
