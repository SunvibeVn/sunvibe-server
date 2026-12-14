package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import tools.jackson.databind.json.JsonMapper;

/**
 * The rate rule of the anonymous report over HTTP (listing-detail E07-S2 spec E07S2-D5; ADR-012 decision 4): five POSTs
 * an hour per address, in a bucket of its own, with no key limit, so the web server's service key never lifts it. Three
 * valid POSTs without the key and two with it are taken; the sixth, with the key, answers 429 {@code RATE_LIMITED} with a
 * {@code Retry-After} of at least 1. The annotations of {@link ListingPublicKeyedRateLimitApiTest}, copied as written, so
 * its context is reused (testing.md): the limiter is on and the service key set there. Its public switch is off, so each
 * valid report answers the same 202 as an unknown code (E07S2-D1) after the rate filter counted it. No other class of
 * that context POSTs a report, and the report's bucket serves no other path, so no other class spends this address's
 * report tokens.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = { "app.security.rate-limit.enabled=true", "app.listing.public-read.enabled=false",
				"app.security.rate-limit.service-keys.current=" + ListingPublicKeyedRateLimitApiTest.KEY })
@ActiveProfiles("test")
class ListingReportRateLimitApiTest {

	private static final String KEY = ListingPublicKeyedRateLimitApiTest.KEY;
	private static final String BODY = "{\"listingCode\":\"TD-2222-2222\",\"category\":\"WRONG_INFORMATION\"}";
	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Value("${local.server.port}")
	private int port;

	private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

	@Test
	void submit_sixthWithinHourEvenWithServiceKey_rateLimitedWithRetryAfter() throws Exception {
		List<Integer> taken = new ArrayList<>();
		for (int i = 0; i < 3; i++) {
			taken.add(post(null).statusCode());
		}
		for (int i = 0; i < 2; i++) {
			taken.add(post(KEY).statusCode());
		}

		HttpResponse<String> sixth = post(KEY);

		long retryAfter = Long.parseLong(sixth.headers().firstValue("Retry-After").orElse("0"));
		assertAll(
				() -> assertEquals(List.of(202, 202, 202, 202, 202), taken),
				() -> assertEquals(429, sixth.statusCode(), sixth.body()),
				() -> assertEquals("RATE_LIMITED", JSON.readTree(sixth.body()).path("code").asString()),
				() -> assertTrue(retryAfter >= 1, "Retry-After " + retryAfter));
	}

	private HttpResponse<String> post(String serviceKey) throws Exception {
		HttpRequest.Builder request = HttpRequest.newBuilder(
						URI.create("http://localhost:" + port + "/api/v1/public/listing-reports"))
				.timeout(Duration.ofSeconds(30))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(BODY));
		if (serviceKey != null) {
			request.header("X-Sunvibe-Service-Key", serviceKey);
		}
		return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
	}
}
