package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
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
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryAction;

/**
 * The internal list and the history in the contract (listing-publish E06-S16a spec 4.1 to 4.3; ST-8): their operation
 * ids, the tag, their parameters with types and formats, their answers, the four schemas with exactly the properties of
 * 4.3, every one required and only the nullable ones nullable, and the history's actions in the domain's order. Read from
 * {@code /v3/api-docs} with the annotations of {@link ListingOpenApiTest}, so no database is needed and its context is
 * reused.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingListOpenApiTest {

	private static final String COLLECTION = "/api/v1/staff/listings";
	private static final String HISTORY = "/api/v1/staff/listings/{listingId}/history";
	private static final String STATES = "[\"UNPUBLISHED\",\"PUBLISHED\",\"PAUSED\",\"URGENTLY_UNPUBLISHED\",\"ARCHIVED\"]";
	private static final String REASONS = "[\"LISTING_STATE\",\"ADVERTISING_RIGHT\",\"TERMS_NOT_IN_EFFECT\","
			+ "\"UNIT_NOT_AVAILABLE\",\"FRESHNESS\"]";
	private static final String ID_PATTERN = "^[0-9A-Z]{26}$";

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
	void openApi_listAndHistory_operationsParametersAnswers() {
		JsonNode list = contract.path("paths").path(COLLECTION).path("get");
		JsonNode history = contract.path("paths").path(HISTORY).path("get");
		assertEquals("getListings", list.path("operationId").asString());
		assertEquals("getListingHistory", history.path("operationId").asString());
		assertEquals(List.of("get"), names(contract.path("paths").path(HISTORY)));
		for (JsonNode operation : List.of(list, history)) {
			String operationId = operation.path("operationId").asString();
			assertEquals("[\"Listing\"]", operation.path("tags").toString(), operationId);
			assertEquals(1, operationsWithId(operationId), operationId);
		}

		// 4.1: every parameter of the list optional, in the query
		Map<String, JsonNode> listParameters = parameters(list);
		assertEquals(List.of("agreementEndFrom", "agreementEndTo", "cursor", "reason", "reconfirmationDue", "state",
				"takedownMarked", "visible"), listParameters.keySet().stream().sorted().toList());
		listParameters.forEach((name, parameter) -> {
			assertEquals("query", parameter.path("in").asString(), name);
			assertFalse(parameter.path("required").asBoolean(false), name);
		});
		assertEquals(STATES, listParameters.get("state").path("schema").path("enum").toString());
		assertEquals(REASONS, listParameters.get("reason").path("schema").path("enum").toString());
		for (String flag : List.of("visible", "reconfirmationDue", "takedownMarked")) {
			assertEquals("boolean", listParameters.get(flag).path("schema").path("type").asString(), flag);
		}
		for (String date : List.of("agreementEndFrom", "agreementEndTo")) {
			assertEquals("string", listParameters.get(date).path("schema").path("type").asString(), date);
			assertEquals("date", listParameters.get(date).path("schema").path("format").asString(), date);
		}
		assertEquals(ID_PATTERN, listParameters.get("cursor").path("schema").path("pattern").asString());

		// 4.2: the path's id, and the cursor
		Map<String, JsonNode> historyParameters = parameters(history);
		assertEquals(List.of("cursor", "listingId"), historyParameters.keySet().stream().sorted().toList());
		assertEquals("path", historyParameters.get("listingId").path("in").asString());
		assertTrue(historyParameters.get("listingId").path("required").asBoolean(false));
		assertEquals("query", historyParameters.get("cursor").path("in").asString());
		assertFalse(historyParameters.get("cursor").path("required").asBoolean(false));
		assertEquals(ID_PATTERN, historyParameters.get("cursor").path("schema").path("pattern").asString());

		Map<JsonNode, List<String>> answers = Map.of(
				list, List.of("200", "400", "401", "403", "500"),
				history, List.of("200", "400", "401", "403", "404", "500"));
		Map<JsonNode, String> successes = Map.of(list, "ListingList", history, "ListingHistory");
		for (Map.Entry<JsonNode, List<String>> expected : answers.entrySet()) {
			JsonNode responses = expected.getKey().path("responses");
			String operationId = expected.getKey().path("operationId").asString();
			assertEquals(expected.getValue(), names(responses).stream().sorted().toList(), operationId);
			for (String status : expected.getValue()) {
				String schema = status.startsWith("2") ? successes.get(expected.getKey()) : "ErrorResponse";
				assertEquals("#/components/schemas/" + schema, schemaRef(responses.path(status)), operationId + status);
			}
			assertTrue(responses.path("400").path("description").asString().contains("VALIDATION_FAILED"), operationId);
			assertTrue(responses.path("403").path("description").asString().contains("FORBIDDEN"), operationId);
		}
		assertTrue(history.path("responses").path("404").path("description").asString().contains("NOT_FOUND"));

		// 4.1, E06S16a-D5: the description names the parameters of the window-narrowing filters
		String description = list.path("description").asString();
		for (String filter : List.of("state", "visible", "reason", "reconfirmationDue", "takedownMarked")) {
			assertTrue(description.contains(filter), filter + ": " + description);
		}
	}

	@Test
	void openApi_listSchemas_exactPropertiesAndNullables() {
		JsonNode schemas = contract.path("components").path("schemas");
		Map<String, List<String>> properties = Map.of(
				"ListingList", List.of("hasMore", "items", "nextCursor"),
				"ListingListItem", List.of("agreementEndDate", "code", "conditionsRead", "createdAt", "listingId",
						"reasonGroups", "reasons", "reconfirmationDue", "state", "takedownMarked", "visible"),
				"ListingHistory", List.of("hasMore", "items", "nextCursor"),
				"ListingHistoryItem", List.of("action", "actorName", "actorType", "occurredAt", "revisionNo"));
		Set<String> nullables = Set.of("ListingList.nextCursor", "ListingListItem.agreementEndDate",
				"ListingHistory.nextCursor", "ListingHistoryItem.revisionNo", "ListingHistoryItem.actorName");
		for (Map.Entry<String, List<String>> expected : properties.entrySet()) {
			JsonNode schema = schemas.path(expected.getKey());
			assertEquals(expected.getValue(), names(schema.path("properties")).stream().sorted().toList(),
					expected.getKey());
			assertEquals(expected.getValue(), requiredOf(schema), expected.getKey() + " " + schema);
			schema.path("properties").properties().forEach(property -> {
				String name = expected.getKey() + "." + property.getKey();
				assertEquals(nullables.contains(name), nullable(property.getValue()), name + " " + property.getValue());
			});
		}

		JsonNode list = schemas.path("ListingList").path("properties");
		assertEquals("#/components/schemas/ListingListItem", list.path("items").path("items").path("$ref").asString());
		assertEquals("boolean", list.path("hasMore").path("type").asString());

		JsonNode item = schemas.path("ListingListItem").path("properties");
		JsonNode display = schemas.path("ListingDisplayAnswer").path("properties");
		assertEquals(STATES, item.path("state").path("enum").toString());
		assertEquals("date-time", item.path("createdAt").path("format").asString());
		assertEquals("date", item.path("agreementEndDate").path("format").asString());
		assertEquals(REASONS, item.path("reasons").path("items").path("enum").toString());
		assertEquals(display.path("reasons").path("items").path("enum"), item.path("reasons").path("items").path("enum"));
		assertEquals(display.path("reasonGroups").path("items").path("enum"),
				item.path("reasonGroups").path("items").path("enum"));
		for (String flag : List.of("visible", "conditionsRead", "reconfirmationDue", "takedownMarked")) {
			assertEquals("boolean", item.path(flag).path("type").asString(), flag);
		}
		assertTrue(item.path("visible").path("description").asString().contains("app.listing.public-read.enabled"),
				item.path("visible").toString());
		assertTrue(item.path("reconfirmationDue").path("description").asString().contains("ARCHIVED"),
				item.path("reconfirmationDue").toString());

		JsonNode history = schemas.path("ListingHistory").path("properties");
		assertEquals("#/components/schemas/ListingHistoryItem",
				history.path("items").path("items").path("$ref").asString());
		JsonNode historyItem = schemas.path("ListingHistoryItem").path("properties");
		assertEquals("[\"STAFF\",\"SYSTEM\"]", historyItem.path("actorType").path("enum").toString());
		assertEquals("int32", historyItem.path("revisionNo").path("format").asString());
		assertEquals("date-time", historyItem.path("occurredAt").path("format").asString());
	}

	@Test
	void openApi_historyAction_enumEqualsDomainValues() {
		List<String> actions = new ArrayList<>();
		contract.path("components").path("schemas").path("ListingHistoryItem").path("properties").path("action")
				.path("enum").forEach(value -> actions.add(value.asString()));

		assertEquals(Arrays.stream(ListingHistoryAction.values()).map(Enum::name).toList(), actions);
	}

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
