package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import tools.jackson.databind.json.JsonMapper;

/**
 * The keyed rate rule of the public list over HTTP (listing-search E07-S13 spec E07S13-D12 to D14; criteria AC-11,
 * AC-13): a valid service key with a visitor IP spends that visitor's 60 a minute, so another visitor of the same key
 * still passes; a wrong key is an anonymous call, whose remote address's 60 a minute a forged {@code X-Forwarded-For}
 * does not move. The switch is off, so the rate filter counts each GET before {@code ListingPublicReadFilter} answers
 * its 404 and no data is needed (plan E07S13-P7); the key's own 1,200 a minute is held by
 * {@code RateLimitFilterServiceKeyTest}. GETs sent back to back: the first 60 answer anything but 429, and a 429
 * {@code RATE_LIMITED} with a {@code Retry-After} arrives within the next 10 (the generous bound of
 * {@code ListingPublicRateLimitApiTest}). A context of its own; the key is a plainly fake test value.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = { "app.security.rate-limit.enabled=true", "app.listing.public-read.enabled=false",
				"app.security.rate-limit.service-keys.current=" + ListingPublicKeyedRateLimitApiTest.KEY })
@ActiveProfiles("test")
class ListingPublicKeyedRateLimitApiTest {

	static final String KEY = "test-key-0000000000000000000000000000000";
	private static final String WRONG_KEY = "test-key-1111111111111111111111111111111";
	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Value("${local.server.port}")
	private int port;

	private final HttpClient client = HttpClient.newHttpClient();

	@Test
	void listGet_validKeyAndVisitorIp_visitorBudgetThenAnotherVisitorPasses() throws Exception {
		for (int i = 0; i < 60; i++) {
			assertNotEquals(429, get(KEY, "203.0.113.10", null).statusCode(), "try " + i);
		}

		assertRateLimitedWithinTen(KEY, "203.0.113.10", false);
		assertEquals(404, get(KEY, "203.0.113.11", null).statusCode(), "another visitor of the same key");
	}

	@Test
	void listGet_invalidKeyWithForwardedFor_addressBudgetThenValidKeyPasses() throws Exception {
		for (int i = 0; i < 60; i++) {
			assertNotEquals(429, get(WRONG_KEY, "203.0.113.20", "192.0.2." + i).statusCode(), "try " + i);
		}

		assertRateLimitedWithinTen(WRONG_KEY, "203.0.113.20", true);
		assertEquals(404, get(KEY, "203.0.113.21", null).statusCode(), "a valid key with its visitor");
	}

	/**
	 * S9-AC-9 (ADR-012 decisions 4, 8; SV-391 item 4): the rule matches the path whatever the query is, so a filter or an
	 * order opens no budget of its own.
	 */
	@Test
	void listGet_filteredAndOrdered_sameVisitorBudget() throws Exception {
		for (int i = 0; i < 60; i++) {
			assertNotEquals(429, get(KEY, "203.0.113.30", null).statusCode(), "try " + i);
		}

		assertRateLimitedWithinTen(KEY, "203.0.113.30", false, "?province=48&sort=RENT_ASC");
	}

	private void assertRateLimitedWithinTen(String key, String visitorIp, boolean forwardedFor) throws Exception {
		assertRateLimitedWithinTen(key, visitorIp, forwardedFor, "");
	}

	/** {@code query} is what stands after the path, its question mark included, or an empty text. */
	private void assertRateLimitedWithinTen(String key, String visitorIp, boolean forwardedFor, String query)
			throws Exception {
		HttpResponse<String> limited = null;
		for (int i = 0; i < 10 && limited == null; i++) {
			HttpResponse<String> response = get(key, visitorIp, forwardedFor ? "192.0.2." + (100 + i) : null, query);
			if (response.statusCode() == 429) {
				limited = response;
			}
		}

		assertNotNull(limited, "no 429 within ten GETs after the first sixty");
		assertEquals("RATE_LIMITED", JSON.readTree(limited.body()).path("code").asString());
		long retryAfter = Long.parseLong(limited.headers().firstValue("Retry-After").orElse("0"));
		assertTrue(retryAfter >= 1, "Retry-After " + retryAfter);
	}

	private HttpResponse<String> get(String key, String visitorIp, String forwardedForOrNull) throws Exception {
		return get(key, visitorIp, forwardedForOrNull, "");
	}

	private HttpResponse<String> get(String key, String visitorIp, String forwardedForOrNull, String query)
			throws Exception {
		HttpRequest.Builder request = HttpRequest.newBuilder(
						URI.create("http://localhost:" + port + "/api/v1/public/listings" + query))
				.timeout(Duration.ofSeconds(30))
				.header("X-Sunvibe-Service-Key", key)
				.header("X-Sunvibe-Visitor-Ip", visitorIp)
				.GET();
		if (forwardedForOrNull != null) {
			request.header("X-Forwarded-For", forwardedForOrNull);
		}
		return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
	}
}
