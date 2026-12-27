package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * The rate rule of the staff list of duplicate cases over HTTP: 60 requests a minute for each address, a HEAD counted as a GET,
 * for the list alone. The calls carry no token, so below the limit the answer is 401. The bucket gains one call a second, which
 * is why the 429 may take some calls more than sixty (as in {@code ListingPublicRateLimitApiTest}, whose context this class
 * shares).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "app.security.rate-limit.enabled=true")
@ActiveProfiles("test")
class CaseListRateLimitApiTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final String LIST = "/api/v1/staff/inventory-cases";

	@Value("${local.server.port}")
	private int port;

	private final HttpClient client = HttpClient.newHttpClient();

	@Test
	void list_backToBack_sixtyPassThenRateLimited() throws Exception {
		for (int i = 0; i < 60; i++) {
			assertEquals(401, get(LIST + "?status=DECIDED&page=" + i).statusCode(), "try " + i);
		}

		HttpResponse<String> limited = firstLimited("GET");
		assertEquals("RATE_LIMITED", JSON.readTree(limited.body()).path("code").asString());
		firstLimited("HEAD");
		// One case is another path: it is not counted, however often it is read
		for (int i = 0; i < 70; i++) {
			assertEquals(401, get(LIST + "/01JN0CASE00000000000000000").statusCode(), "case " + i);
		}
	}

	/** The first 429 of the list, which says when to come back. */
	private HttpResponse<String> firstLimited(String method) throws Exception {
		HttpResponse<String> limited = null;
		for (int i = 0; i < 10 && limited == null; i++) {
			HttpResponse<String> response = send(method, LIST);
			if (response.statusCode() == 429) {
				limited = response;
			}
		}
		assertNotNull(limited, "no 429 within ten calls of " + method + " after the first sixty");
		long retryAfter = Long.parseLong(limited.headers().firstValue("Retry-After").orElse("0"));
		assertTrue(retryAfter >= 1, "Retry-After " + retryAfter);
		return limited;
	}

	private HttpResponse<String> get(String path) throws Exception {
		return send("GET", path);
	}

	private HttpResponse<String> send(String method, String path) throws Exception {
		return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(30))
				.method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
	}
}
