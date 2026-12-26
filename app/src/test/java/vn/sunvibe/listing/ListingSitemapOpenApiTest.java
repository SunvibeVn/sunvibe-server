package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The sitemap feed in the contract (listing-detail E07-S4 spec 4.1): one operation,
 * {@code listPublicListingSitemapEntries}, GET, tag {@code Public listing}, no {@code security} entry; the optional code
 * {@code after} with its pattern and the web server's optional key header; its five answers; two schemas whose properties
 * are all required, the place codes and the next code nullable. Read from {@code /v3/api-docs} with the annotations of
 * {@link ListingPublicOpenApiTest}, so its context is reused.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingSitemapOpenApiTest {

	private static final String FEED = "/api/v1/public/listings/sitemap-entries";
	private static final String CODE_PATTERN = "^TD-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}$";

	@Value("${local.server.port}")
	private int port;

	private JsonNode contract;

	@BeforeAll
	void readContract() throws Exception {
		try (HttpClient http = HttpClient.newHttpClient()) {
			HttpResponse<String> response = http.send(
					HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v3/api-docs")).GET().build(),
					HttpResponse.BodyHandlers.ofString());
			assertEquals(200, response.statusCode(), "status " + response.statusCode());
			contract = JsonMapper.builder().build().readTree(response.body());
		}
	}

	@Test
	void openApi_sitemapEntries_operationParametersAnswers() {
		JsonNode path = contract.path("paths").path(FEED);
		assertEquals(List.of("get"), names(path));
		JsonNode operation = path.path("get");

		assertEquals("listPublicListingSitemapEntries", operation.path("operationId").asString());
		assertEquals("[\"Public listing\"]", operation.path("tags").toString());
		assertFalse(operation.has("security"), operation.toString());
		List<String> parameters = new ArrayList<>();
		operation.path("parameters").forEach(parameter -> parameters.add(parameter.path("name").asString() + " "
				+ parameter.path("in").asString() + " required " + parameter.path("required").asBoolean(false) + " "
				+ parameter.path("schema").path("type").asString() + " "
				+ parameter.path("schema").path("pattern").asString("-")));
		assertEquals(List.of("X-Sunvibe-Service-Key header required false string -",
				"after query required false string " + CODE_PATTERN), parameters.stream().sorted().toList());

		JsonNode responses = operation.path("responses");
		List<String> answers = new ArrayList<>();
		for (String status : names(responses).stream().sorted().toList()) {
			JsonNode answer = responses.path(status);
			answers.add(status + " " + schemaRef(answer) + (answer.path("headers").has("Cache-Control") ? " no-store " : " ")
					+ answer.path("description").asString().split("[ :]")[0]);
		}
		String error = "#/components/schemas/ErrorResponse";
		assertEquals(List.of("200 #/components/schemas/ListingSitemapEntriesResponse no-store Up",
				"400 " + error + " no-store VALIDATION_FAILED", "404 " + error + " no-store NOT_FOUND",
				"429 " + error + " RATE_LIMITED", "500 " + error + " no-store INTERNAL_ERROR"), answers);
		String refused = responses.path("400").path("description").asString();
		assertTrue(refused.contains("after") && refused.endsWith("MALFORMED_REQUEST: the query cannot be read"), refused);
	}

	@Test
	void openApi_sitemapEntries_schemasNullableFields() {
		JsonNode schemas = contract.path("components").path("schemas");
		JsonNode answer = schemas.path("ListingSitemapEntriesResponse");
		JsonNode entry = schemas.path("ListingSitemapEntryResponse");

		assertEquals(List.of("[entries, nextAfter] required [entries, nextAfter] nullable [nextAfter]",
						"[code, lastChangedAt, provinceCode, urlWords, wardCode] required"
								+ " [code, lastChangedAt, provinceCode, urlWords, wardCode] nullable [provinceCode, wardCode]"),
				List.of(shapeOf(answer), shapeOf(entry)));
		JsonNode entries = answer.path("properties").path("entries");
		assertEquals(List.of("array", "250", "#/components/schemas/ListingSitemapEntryResponse", "date-time",
						"^([a-z0-9]+(-[a-z0-9]+)*)?$"),
				List.of(entries.path("type").asString(), entries.path("maxItems").asString(),
						entries.path("items").path("$ref").asString(),
						entry.path("properties").path("lastChangedAt").path("format").asString(),
						entry.path("properties").path("urlWords").path("pattern").asString()));
	}

	private static String shapeOf(JsonNode schema) {
		JsonNode properties = schema.path("properties");
		List<String> required = new ArrayList<>();
		schema.path("required").forEach(field -> required.add(field.asString()));
		List<String> nullable = names(properties).stream().filter(name -> isNullable(properties.path(name))).sorted()
				.toList();
		return names(properties).stream().sorted().toList() + " required " + required.stream().sorted().toList()
				+ " nullable " + nullable;
	}

	private static boolean isNullable(JsonNode property) {
		if (property.path("nullable").asBoolean(false)) {
			return true;
		}
		List<String> types = new ArrayList<>();
		property.path("type").forEach(type -> types.add(type.asString()));
		return types.contains("null");
	}

	private static String schemaRef(JsonNode answer) {
		List<JsonNode> contents = new ArrayList<>();
		answer.path("content").forEach(contents::add);
		assertEquals(1, contents.size(), answer.toString());
		return contents.getFirst().path("schema").path("$ref").asString();
	}

	private static List<String> names(JsonNode node) {
		List<String> names = new ArrayList<>();
		node.properties().forEach(entry -> names.add(entry.getKey()));
		return names;
	}
}
