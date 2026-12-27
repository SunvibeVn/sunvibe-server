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
 * The rate rule of the staff list of duplicate cases over HTTP: 60 GETs a minute for each address, for the list alone. The
 * limiter counts before the sign-in check, so calls without a token show it. The bucket gains one call a second, which is why
 * the 429 may take some calls more than sixty (as in {@code ListingPublicRateLimitApiTest}, whose context this class shares).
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

		HttpResponse<String> limited = null;
		for (int i = 0; i < 10 && limited == null; i++) {
			HttpResponse<String> response = get(LIST);
			if (response.statusCode() == 429) {
				limited = response;
			}
		}

		assertNotNull(limited, "no 429 within ten GETs after the first sixty");
		assertEquals("RATE_LIMITED", JSON.readTree(limited.body()).path("code").asString());
		long retryAfter = Long.parseLong(limited.headers().firstValue("Retry-After").orElse("0"));
		assertTrue(retryAfter >= 1, "Retry-After " + retryAfter);
		// One case is another path: it is not counted, however often it is read
		for (int i = 0; i < 70; i++) {
			assertEquals(401, get(LIST + "/01JN0CASE00000000000000000").statusCode(), "case " + i);
		}
	}

	private HttpResponse<String> get(String path) throws Exception {
		return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(30))
				.GET().build(), HttpResponse.BodyHandlers.ofString());
	}
}
