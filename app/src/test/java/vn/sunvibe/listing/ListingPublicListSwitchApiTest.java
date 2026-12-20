package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.shared.logging.CorrelationId;

/**
 * With the public read's switch off (listing-search E07-S13 spec E07S13-D11; criterion AC-13) an anonymous GET of the
 * list path answers the one 404 through the whole filter chain, with {@code Cache-Control: no-store} and the
 * correlation id, whatever its page: the page is not read while off. The context of {@code ListingPublicSwitchApiTest}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "app.listing.public-read.enabled=false")
@ActiveProfiles("test")
class ListingPublicListSwitchApiTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Value("${local.server.port}")
	private int port;

	private final HttpClient client = HttpClient.newHttpClient();

	@Test
	void get_switchOffList_theOneNotFound() throws Exception {
		for (String uri : List.of("/api/v1/public/listings", "/api/v1/public/listings?page=abc")) {
			HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + uri))
					.timeout(Duration.ofSeconds(30))
					.GET()
					.build();

			HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

			assertEquals(404, response.statusCode(), uri + " " + response.body());
			assertEquals("no-store", response.headers().firstValue("Cache-Control").orElse(null), uri);
			JsonNode body = JSON.readTree(response.body());
			assertEquals("NOT_FOUND", body.path("code").asString(), uri);
			assertEquals("The resource was not found.", body.path("message").asString(), uri);
			assertEquals(0, body.path("errors").size(), uri);
			assertEquals(response.headers().firstValue(CorrelationId.HEADER).orElse(""),
					body.path("correlationId").asString(), uri);
		}
	}

	/**
	 * listing-search E07-S8 spec S8-AC-9: the switch matches the path and the method, never the query, so a filtered,
	 * ordered read answers the same one 404 while off; the filter answers before any parameter is bound.
	 */
	@Test
	void get_switchOffFilteredList_theOneNotFound() throws Exception {
		String uri = "/api/v1/public/listings?province=48&ward=20194&ward=20242&sort=RENT_ASC&page=2";
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + uri))
				.timeout(Duration.ofSeconds(30))
				.GET()
				.build();

		HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

		assertEquals(404, response.statusCode(), response.body());
		assertEquals("no-store", response.headers().firstValue("Cache-Control").orElse(null));
		JsonNode body = JSON.readTree(response.body());
		assertEquals("NOT_FOUND", body.path("code").asString());
		assertEquals("The resource was not found.", body.path("message").asString());
		assertEquals(0, body.path("errors").size());
		assertEquals(response.headers().firstValue(CorrelationId.HEADER).orElse(""),
				body.path("correlationId").asString());
	}
}
