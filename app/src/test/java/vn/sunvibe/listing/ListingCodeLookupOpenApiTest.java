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
import java.util.Locale;
import java.util.Map;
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
 * The code lookup in the contract (listing-detail E07-S15b spec 3.1, 3.2; ST-7; LK-17's API part): its operation id, tag,
 * answers and parameter, the two schemas with exactly the properties of 3.2, every one required, their enums, the found
 * listing as a reference or null, and no property that names a line or wording. Read from {@code /v3/api-docs} with the
 * annotations of {@link ListingListOpenApiTest}, so no database is needed and its context is reused. Each method starts
 * with an assertion that fails when its operation or schema is absent or misnamed.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingCodeLookupOpenApiTest {

	private static final String CODE_LOOKUP = "/api/v1/staff/listings/code-lookup";
	private static final String OPERATION_ID = "getListingCodeLookup";
	private static final String LOOKUP = "ListingCodeLookup";
	private static final String LISTING = "ListingCodeLookupListing";
	private static final List<String> LOOKUP_PROPERTIES = List.of("listing", "outcome");
	private static final List<String> LISTING_PROPERTIES = List.of("assignedSaleName", "assignedToViewer", "code",
			"conditionsRead", "listingId", "propertyType", "provinceName", "reasonGroups", "reasons", "state", "visible",
			"wardName", "wardType");
	private static final String STATES = "[\"UNPUBLISHED\",\"PUBLISHED\",\"PAUSED\",\"URGENTLY_UNPUBLISHED\",\"ARCHIVED\"]";
	private static final String REASONS = "[\"LISTING_STATE\",\"ADVERTISING_RIGHT\",\"TERMS_NOT_IN_EFFECT\","
			+ "\"UNIT_NOT_AVAILABLE\",\"FRESHNESS\"]";
	private static final String GROUPS = "[\"NO_AGREEMENT\",\"NOT_IN_EFFECT\",\"NOT_STARTED\",\"SUSPENDED\",\"ENDED\","
			+ "\"BASIS\",\"PROPERTY\",\"UNIT\",\"OWNER\"]";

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

	/** Spec 3.1: one operation with the id, under the tag, its five answers and the one query parameter. */
	@Test
	void openApi_codeLookup_operationAnswersParameter() {
		assertEquals(1, operationsWithId(OPERATION_ID));
		JsonNode operation = contract.path("paths").path(CODE_LOOKUP).path("get");
		assertEquals(OPERATION_ID, operation.path("operationId").asString());
		assertEquals("[\"Listing\"]", operation.path("tags").toString());

		JsonNode responses = operation.path("responses");
		List<String> statuses = List.of("200", "400", "401", "403", "500");
		assertEquals(statuses, names(responses).stream().sorted().toList());
		for (String status : statuses) {
			String schema = status.startsWith("2") ? LOOKUP : "ErrorResponse";
			assertEquals("#/components/schemas/" + schema, schemaRef(responses.path(status)), status);
		}
		assertTrue(responses.path("400").path("description").asString().contains("VALIDATION_FAILED"));
		assertTrue(responses.path("403").path("description").asString().contains("FORBIDDEN"));
		assertTrue(responses.path("500").path("description").asString().contains("INTERNAL_ERROR"));

		Map<String, JsonNode> parameters = parameters(operation);
		assertEquals(List.of("code"), parameters.keySet().stream().toList());
		assertEquals("query", parameters.get("code").path("in").asString());
		assertEquals("string", parameters.get("code").path("schema").path("type").asString());
		assertEquals(300, parameters.get("code").path("schema").path("maxLength").asInt());
	}

	/** Spec 3.2: exactly the properties, every one required, the enums, the listing as a reference or null. */
	@Test
	void openApi_codeLookupSchemas_requiredEnumsNullable() {
		JsonNode schemas = contract.path("components").path("schemas");
		JsonNode lookup = schemas.path(LOOKUP);
		JsonNode listing = schemas.path(LISTING);
		assertEquals(LOOKUP_PROPERTIES, names(lookup.path("properties")).stream().sorted().toList());
		assertEquals(LISTING_PROPERTIES, names(listing.path("properties")).stream().sorted().toList());

		assertEquals(LOOKUP_PROPERTIES, requiredOf(lookup), lookup.toString());
		assertEquals(LISTING_PROPERTIES, requiredOf(listing), listing.toString());

		JsonNode outcome = lookup.path("properties").path("outcome");
		JsonNode properties = listing.path("properties");
		assertEquals("[\"FOUND\",\"NO_MATCH\",\"OWNER_REQUEST_CODE\"]", outcome.path("enum").toString());
		assertEquals("[\"HOUSE\",\"WHOLE_BUILDING\",\"VILLA\",\"HOMESTAY\",\"CONDOTEL\",\"APARTMENT\",null]",
				properties.path("propertyType").path("enum").toString());
		assertEquals("[\"WARD\",\"COMMUNE\",\"SPECIAL_ZONE\",null]", properties.path("wardType").path("enum").toString());
		assertEquals(STATES, properties.path("state").path("enum").toString());
		assertEquals(REASONS, properties.path("reasons").path("items").path("enum").toString());
		assertEquals(GROUPS, properties.path("reasonGroups").path("items").path("enum").toString());
		for (String flag : List.of("visible", "conditionsRead", "assignedToViewer")) {
			assertEquals("boolean", properties.path(flag).path("type").asString(), flag);
		}

		JsonNode found = lookup.path("properties").path("listing");
		assertFalse(found.has("$ref"), found.toString());
		assertFalse(found.has("type"), found.toString());
		assertEquals(2, found.path("anyOf").size(), found.toString());
		assertEquals("#/components/schemas/" + LISTING, found.path("anyOf").path(0).path("$ref").asString());
		assertEquals("null", found.path("anyOf").path(1).path("type").asString());

		Set<String> nullables = Set.of(LOOKUP + ".listing", LISTING + ".propertyType", LISTING + ".wardName",
				LISTING + ".wardType", LISTING + ".provinceName", LISTING + ".assignedSaleName");
		for (String schema : List.of(LOOKUP, LISTING)) {
			schemas.path(schema).path("properties").properties().forEach(property -> {
				String name = schema + "." + property.getKey();
				assertEquals(nullables.contains(name), nullable(property.getValue()), name + " " + property.getValue());
			});
		}
		for (String nullableEnum : List.of("propertyType", "wardType")) {
			assertTrue(listsNull(properties.path(nullableEnum)), nullableEnum);
		}
	}

	/** LK-17, E07S15b-D14: no property of either schema names a line or a wording to say. */
	@Test
	void openApi_codeLookupSchemas_noLineOrWording() {
		JsonNode schemas = contract.path("components").path("schemas");
		assertEquals(LOOKUP_PROPERTIES, names(schemas.path(LOOKUP).path("properties")).stream().sorted().toList());
		assertEquals(LISTING_PROPERTIES, names(schemas.path(LISTING).path("properties")).stream().sorted().toList());

		List<String> worded = new ArrayList<>();
		for (String name : names(schemas.path(LOOKUP).path("properties"))) {
			worded.addAll(wordedOrEmpty(name));
		}
		for (String name : names(schemas.path(LISTING).path("properties"))) {
			worded.addAll(wordedOrEmpty(name));
		}
		assertEquals(List.of(), worded);
	}

	private static List<String> wordedOrEmpty(String name) {
		String lower = name.toLowerCase(Locale.ROOT);
		for (String word : List.of("line", "say", "script", "wording")) {
			if (lower.contains(word)) {
				return List.of(name);
			}
		}
		return List.of();
	}

	private static boolean listsNull(JsonNode property) {
		for (JsonNode value : property.path("enum")) {
			if (value.isNull()) {
				return true;
			}
		}
		return false;
	}

	// ==================== the helpers of ListingListOpenApiTest (:189-241), copied ====================

	/** SV-020: a nullable property's type lists {@code null}; a non-nullable one is a single type. */
	private static boolean nullable(JsonNode property) {
		JsonNode type = property.path("type");
		if (type.isArray()) {
			for (JsonNode value : type) {
				if ("null".equals(value.asString())) {
					return true;
				}
			}
		}
		for (JsonNode alternative : property.path("anyOf")) {
			if ("null".equals(alternative.path("type").asString())) {
				return true;
			}
		}
		return false;
	}

	private static Map<String, JsonNode> parameters(JsonNode operation) {
		Map<String, JsonNode> byName = new java.util.HashMap<>();
		operation.path("parameters").forEach(parameter -> byName.put(parameter.path("name").asString(), parameter));
		return byName;
	}

	private int operationsWithId(String operationId) {
		int[] count = {0};
		contract.path("paths").properties().forEach(entry -> entry.getValue().properties().forEach(operation -> {
			if (operationId.equals(operation.getValue().path("operationId").asString())) {
				count[0]++;
			}
		}));
		return count[0];
	}

	private static List<String> names(JsonNode node) {
		List<String> names = new ArrayList<>();
		node.properties().forEach(entry -> names.add(entry.getKey()));
		return names;
	}

	private static List<String> requiredOf(JsonNode schema) {
		List<String> required = new ArrayList<>();
		schema.path("required").forEach(field -> required.add(field.asString()));
		return required.stream().sorted().toList();
	}

	/** The schema of the one media type of an answer. */
	private static String schemaRef(JsonNode response) {
		List<JsonNode> contents = new ArrayList<>();
		response.path("content").forEach(contents::add);
		assertEquals(1, contents.size(), response.toString());
		return contents.get(0).path("schema").path("$ref").asString();
	}
}
