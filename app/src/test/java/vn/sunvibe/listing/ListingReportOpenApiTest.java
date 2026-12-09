package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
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
 * The anonymous report in the contract (listing-detail E07-S2 spec 4.1, E07S2-D12): one operation,
 * {@code submitListingReport}, POST, tag {@code Public listing}, no {@code security} entry; 202
 * {@code ListingReportAccepted} and 400, 413, 429 and 500 as {@code ErrorResponse}, each code named in its answer; the
 * request's five properties, two required, the six reasons; the consent's two required properties; the channel required
 * and nullable. Read from {@code /v3/api-docs} with the annotations of {@link ListingPublicOpenApiTest}, so its context
 * is reused.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingReportOpenApiTest {

	private static final String PATH = "/api/v1/public/listing-reports";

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
	void openApi_submitListingReport_operationTagNoSecurity() {
		JsonNode path = contract.path("paths").path(PATH);
		JsonNode operation = path.path("post");

		assertAll(
				() -> assertEquals(List.of("post"), names(path)),
				() -> assertEquals("submitListingReport", operation.path("operationId").asString()),
				() -> assertEquals("[\"Public listing\"]", operation.path("tags").toString()),
				() -> assertFalse(operation.has("security"), operation.toString()),
				() -> assertFalse(operation.has("parameters"), operation.toString()),
				() -> assertEquals("#/components/schemas/ListingReportRequest",
						operation.path("requestBody").path("content").path("application/json").path("schema")
								.path("$ref").asString()),
				() -> assertTrue(operation.path("requestBody").path("required").asBoolean(false)));
	}

	@Test
	void openApi_submitListingReport_declaredAnswersWithCodes() {
		JsonNode responses = contract.path("paths").path(PATH).path("post").path("responses");

		List<String> refs = new ArrayList<>();
		for (String status : List.of("202", "400", "413", "429", "500")) {
			refs.add(status + " " + schemaRef(responses.path(status)));
		}
		assertAll(
				() -> assertEquals(List.of("202", "400", "413", "429", "500"), names(responses).stream().sorted().toList()),
				() -> assertEquals(List.of("202 #/components/schemas/ListingReportAccepted",
						"400 #/components/schemas/ErrorResponse", "413 #/components/schemas/ErrorResponse",
						"429 #/components/schemas/ErrorResponse", "500 #/components/schemas/ErrorResponse"), refs),
				() -> assertTrue(description(responses, "400").contains("VALIDATION_FAILED")),
				() -> assertTrue(description(responses, "400").contains("MALFORMED_REQUEST")),
				() -> assertTrue(description(responses, "413").startsWith("PAYLOAD_TOO_LARGE")),
				() -> assertTrue(description(responses, "429").startsWith("RATE_LIMITED")),
				() -> assertTrue(description(responses, "500").startsWith("INTERNAL_ERROR")),
				() -> assertTrue(responses.path("202").path("headers").has("Cache-Control")));
	}

	@Test
	void openApi_listingReportRequest_propertiesRequiredEnum() {
		JsonNode schema = schema("ListingReportRequest");
		JsonNode properties = schema.path("properties");

		assertAll(
				() -> assertEquals(List.of("category", "consent", "contact", "description", "listingCode"),
						names(properties).stream().sorted().toList()),
				() -> assertEquals(List.of("category", "listingCode"), texts(schema.path("required")).stream().sorted()
						.toList()),
				() -> assertEquals("[\"WRONG_INFORMATION\",\"ALREADY_RENTED\",\"SUSPECTED_SCAM\",\"MONEY_REQUESTED\","
						+ "\"PRIVACY_EXPOSURE\",\"OTHER\"]", properties.path("category").path("enum").toString()),
				() -> assertEquals("32", properties.path("listingCode").path("maxLength").asString()),
				() -> assertEquals("1000", properties.path("description").path("maxLength").asString()),
				() -> assertEquals("254", properties.path("contact").path("maxLength").asString()),
				() -> assertEquals("#/components/schemas/ListingReportConsentInput",
						properties.path("consent").path("$ref").asString()),
				() -> assertFalse(isNullable(properties.path("description")) || isNullable(properties.path("contact")),
						"an optional field is omitted, not null"));
	}

	@Test
	void openApi_listingReportConsentInput_shape() {
		JsonNode schema = schema("ListingReportConsentInput");
		JsonNode properties = schema.path("properties");

		assertAll(
				() -> assertEquals(List.of("accepted", "noticeVersion"), names(properties).stream().sorted().toList()),
				() -> assertEquals(List.of("accepted", "noticeVersion"), texts(schema.path("required")).stream().sorted()
						.toList()),
				() -> assertEquals("boolean", properties.path("accepted").path("type").asString()),
				() -> assertEquals("40", properties.path("noticeVersion").path("maxLength").asString()));
	}

	@Test
	void openApi_listingReportAccepted_channelRequiredNullable() {
		JsonNode schema = schema("ListingReportAccepted");

		assertAll(
				() -> assertEquals(List.of("companyChannel"), names(schema.path("properties"))),
				() -> assertEquals(List.of("companyChannel"), texts(schema.path("required"))),
				() -> assertTrue(isNullable(schema.path("properties").path("companyChannel"))));
	}

	@Test
	void openApi_operationId_unique() {
		List<String> withTheId = new ArrayList<>();
		contract.path("paths").properties().forEach(entry -> entry.getValue().properties().forEach(operation -> {
			if ("submitListingReport".equals(operation.getValue().path("operationId").asString())) {
				withTheId.add(operation.getKey() + " " + entry.getKey());
			}
		}));

		assertEquals(List.of("post " + PATH), withTheId);
	}

	private JsonNode schema(String name) {
		return contract.path("components").path("schemas").path(name);
	}

	private static String description(JsonNode responses, String status) {
		return responses.path(status).path("description").asString();
	}

	private static String schemaRef(JsonNode answer) {
		String[] reference = {""};
		answer.path("content").properties().forEach(media -> {
			if (reference[0].isEmpty()) {
				reference[0] = media.getValue().path("schema").path("$ref").asString("");
			}
		});
		return reference[0];
	}

	private static boolean isNullable(JsonNode property) {
		boolean[] nullable = {property.path("nullable").asBoolean(false)};
		JsonNode type = property.path("type");
		if (type.isArray()) {
			type.forEach(option -> nullable[0] |= "null".equals(option.asString()));
		} else {
			nullable[0] |= "null".equals(type.asString(""));
		}
		property.path("anyOf").forEach(option -> nullable[0] |= "null".equals(option.path("type").asString()));
		return nullable[0];
	}

	private static List<String> texts(JsonNode array) {
		List<String> texts = new ArrayList<>();
		array.forEach(value -> texts.add(value.asString()));
		return texts;
	}

	private static List<String> names(JsonNode node) {
		List<String> names = new ArrayList<>();
		node.properties().forEach(entry -> names.add(entry.getKey()));
		return names;
	}
}
