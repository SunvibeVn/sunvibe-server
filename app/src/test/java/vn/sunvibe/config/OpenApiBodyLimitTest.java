package vn.sunvibe.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The 413 of the common body limit in the contract (auth-email-access hardening spec section 8), read from
 * {@code /v3/api-docs} on the H2 test profile like {@code OpenApiContractShapesTest}, whose context it shares.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OpenApiBodyLimitTest {

	private static final String SURVEY_UPLOAD = "PUT /api/v1/staff/survey-media/{mediaId}/content";
	private static final String LISTING_UPLOAD = "PUT /api/v1/staff/listings/{listingId}/photos/{photoId}/content";
	/** Reads no body and answers every request alike (listing-detail E07-S3 spec E07S3-D1). */
	private static final String LISTING_REPORT = "POST /api/v1/public/listing-reports";

	@Value("${local.server.port}")
	private int port;

	private JsonNode contract;

	@BeforeAll
	void readContract() throws Exception {
		try (HttpClient http = HttpClient.newHttpClient()) {
			HttpResponse<String> response = http.send(
					HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v3/api-docs")).GET().build(),
					HttpResponse.BodyHandlers.ofString());
			assertThat(response.statusCode()).isEqualTo(200);
			contract = JsonMapper.builder().build().readTree(response.body());
		}
	}

	/** A new write is covered when it is added; one that takes a body by another method than these is found here too. */
	@Test
	void everyWriteOrBody_declares413() {
		List<String> without = new ArrayList<>();
		contract.path("paths").properties().forEach(path -> path.getValue().properties().forEach(operation -> {
			boolean write = Set.of("post", "put", "patch").contains(operation.getKey());
			JsonNode tooLarge = operation.getValue().path("responses").path("413");
			if ((write || operation.getValue().has("requestBody")) && tooLarge.isMissingNode()) {
				without.add(operation.getKey().toUpperCase(Locale.ROOT) + " " + path.getKey());
			}
			else if (!tooLarge.isMissingNode()) {
				assertThat(tooLarge.path("description").asString()).as(path.getKey()).startsWith("PAYLOAD_TOO_LARGE");
				assertThat(tooLarge.path("content").path("*/*").path("schema").path("$ref").asString())
						.as(path.getKey()).isEqualTo("#/components/schemas/ErrorResponse");
			}
		}));

		assertThat(without).containsExactly(LISTING_REPORT);
	}

	@Test
	void description_namesTheLimitOfThePath() {
		assertThat(description("/api/v1/auth/login", "post")).isEqualTo("PAYLOAD_TOO_LARGE: the body is above 16 KiB");
		assertThat(description("/api/v1/me/password/change", "post"))
				.isEqualTo("PAYLOAD_TOO_LARGE: the body is above 16 KiB");
		assertThat(description("/api/v1/staff/owner-leads/assignments", "post"))
				.isEqualTo("PAYLOAD_TOO_LARGE: the body is above 1 MiB");
	}

	/** A route with a stricter limit, or with its own rule, keeps the text that says so. */
	@Test
	void description_ofARouteWithItsOwnLimit_isKept() {
		assertThat(description("/api/v1/public/owner-intake-requests", "post"))
				.isEqualTo("PAYLOAD_TOO_LARGE: body over 16 KB");
		for (String upload : List.of(SURVEY_UPLOAD, LISTING_UPLOAD)) {
			assertThat(description(upload.substring("PUT ".length()), "put"))
					.isEqualTo("PAYLOAD_TOO_LARGE: Content-Length above 20 MiB");
		}
	}

	private String description(String path, String method) {
		return contract.path("paths").path(path).path(method).path("responses").path("413").path("description")
				.asString();
	}
}
