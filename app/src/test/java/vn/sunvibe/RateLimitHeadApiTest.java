package vn.sunvibe;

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

/**
 * A HEAD spends the request limit of the GET over HTTP, on a path whose rule allows 60 a minute: 30 of each, sent back to
 * back, answer anything but 429, and a 429 arrives within the next 10 (the generous bound of
 * {@code ListingPublicRateLimitApiTest}, whose context this is). The two classes use paths with different buckets, so
 * neither spends the other's.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "app.security.rate-limit.enabled=true")
@ActiveProfiles("test")
class RateLimitHeadApiTest {

	private static final String PATH = "/api/v1/public/listings";

	@Value("${local.server.port}")
	private int port;

	private final HttpClient client = HttpClient.newHttpClient();

	@Test
	void head_backToBackWithGet_oneBudgetThenRateLimitedWithoutABody() throws Exception {
		for (int i = 0; i < 30; i++) {
			assertNotEquals(429, send("GET").statusCode(), "GET " + i);
			assertEquals(401, send("HEAD").statusCode(), "HEAD " + i);
		}

		HttpResponse<String> limited = null;
		for (int i = 0; i < 10 && limited == null; i++) {
			HttpResponse<String> response = send("HEAD");
			if (response.statusCode() == 429) {
				limited = response;
			}
		}

		assertNotNull(limited, "no 429 within ten HEADs after 30 GETs and 30 HEADs");
		assertEquals("", limited.body());
		long retryAfter = Long.parseLong(limited.headers().firstValue("Retry-After").orElse("0"));
		assertTrue(retryAfter >= 1, "Retry-After " + retryAfter);
		for (int i = 0; i < 10; i++) {
			assertEquals(200, send("OPTIONS").statusCode(), "a preflight is not limited, try " + i);
		}
	}

	/** An OPTIONS is a preflight of a GET from the web app. */
	private HttpResponse<String> send(String method) throws Exception {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + PATH))
				.timeout(Duration.ofSeconds(30))
				.method(method, HttpRequest.BodyPublishers.noBody());
		if ("OPTIONS".equals(method)) {
			request.header("Origin", "http://localhost:3000").header("Access-Control-Request-Method", "GET");
		}
		return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
	}
}
