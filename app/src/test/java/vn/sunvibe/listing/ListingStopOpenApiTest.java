package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The five stop operations and their eight schemas in the contract (listing-publish E06-S8 spec sections 4.1 to 4.6,
 * E06S8-D16, ST-18): explicit operationIds, the tag, each answer's status and the codes and roles its description names,
 * the bodies by reference; every property required, only the five that the server can send null nullable, each nullable
 * reference as {@code anyOf} of its reference and null, every closed list listed, the note's edge bound. The operations
 * declare {@code bearerAuth}, as every operation that needs a sign-in (the shared configuration writes it). Read
 * from {@code /v3/api-docs} with the annotations of {@link ListingPublicationOpenApiTest}, so its context is reused.
 * Pinned before listing-publish E06-S9 (spec section 8.1), which keeps these tests as they are but for the edits its
 * section 8.3 lists.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingStopOpenApiTest {

	private static final String BASE = "/api/v1/staff/listings/{listingId}";
	private static final List<String> COMMANDS = List.of("pauseListing", "resumeListing", "takeDownListing",
			"reinstateListing");
	private static final List<String> SCHEMAS = List.of("ListingPauseRequest", "ListingResumptionRequest",
			"ListingTakedownRequest", "ListingReinstatementRequest", "ListingStateChange", "ListingStops",
			"ListingStopsPause", "ListingStopsTakedown");
	private static final List<String> PAUSE_GROUPS = List.of("OWNER_DEFERRAL", "CONTENT_EDIT", "OTHER");
	private static final List<String> TAKEDOWN_GROUPS = List.of("SUSPECTED_FRAUD", "COMPLAINT", "SERIOUS_DATA_ERROR",
			"OWNER_URGENT_REPORT");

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
	void operations_idsTagAnswersAndCodes() {
		Map<String, String> operations = new LinkedHashMap<>();
		operations.put("pauseListing", "post " + BASE + "/pause");
		operations.put("resumeListing", "post " + BASE + "/resumption");
		operations.put("takeDownListing", "post " + BASE + "/takedown");
		operations.put("reinstateListing", "post " + BASE + "/reinstatement");
		operations.put("getListingStops", "get " + BASE + "/stops");
		Map<String, List<String>> found = new LinkedHashMap<>();
		Map<String, List<String>> expected = new LinkedHashMap<>();
		operations.forEach((operationId, operation) -> {
			found.put(operationId, operationsWithId(operationId));
			expected.put(operationId, List.of(operation));
		});
		assertEquals(expected, found);

		Map<String, List<String>> statuses = new LinkedHashMap<>();
		Map<String, String> successes = new LinkedHashMap<>();
		Map<String, String> bodies = new LinkedHashMap<>();
		List<String> wrong = new ArrayList<>();
		for (String operationId : operations.keySet()) {
			JsonNode operation = operation(operationId);
			if (!"[\"Listing\"]".equals(operation.path("tags").toString())) {
				wrong.add(operationId + " tags " + operation.path("tags"));
			}
			if (!"[{\"bearerAuth\":[]}]".equals(operation.path("security").toString())) {
				wrong.add(operationId + " security " + operation.path("security"));
			}
			JsonNode responses = operation.path("responses");
			statuses.put(operationId, names(responses).stream().sorted().toList());
			for (String status : names(responses)) {
				String schema = schemaRef(responses.path(status));
				if (status.startsWith("2")) {
					successes.put(operationId, schema);
				} else if (!"#/components/schemas/ErrorResponse".equals(schema)) {
					wrong.add(operationId + " " + status + " " + schema);
				}
			}
			bodies.put(operationId, operation.path("requestBody").path("content").path("application/json")
					.path("schema").path("$ref").asString(""));
		}
		assertEquals(List.of(), wrong);
		List<String> commandStatuses = List.of("200", "400", "401", "403", "404", "409", "413", "500", "503");
		assertEquals(Map.of("pauseListing", commandStatuses, "resumeListing", commandStatuses, "takeDownListing",
				commandStatuses, "reinstateListing", commandStatuses, "getListingStops",
				List.of("200", "401", "403", "404", "500")), statuses);
		String change = "#/components/schemas/ListingStateChange";
		assertEquals(Map.of("pauseListing", change, "resumeListing", change, "takeDownListing", change,
				"reinstateListing", change, "getListingStops", "#/components/schemas/ListingStops"), successes);
		assertEquals(Map.of("pauseListing", "#/components/schemas/ListingPauseRequest",
				"resumeListing", "#/components/schemas/ListingResumptionRequest",
				"takeDownListing", "#/components/schemas/ListingTakedownRequest",
				"reinstateListing", "#/components/schemas/ListingReinstatementRequest",
				"getListingStops", ""), bodies);

		// each description names its codes and, for the 403, the roles the gate admits
		Map<String, List<String>> codes = new LinkedHashMap<>();
		for (String command : COMMANDS) {
			codes.put(command + " 400", List.of("VALIDATION_FAILED", "MALFORMED_REQUEST", "dataVersion"));
			codes.put(command + " 404", List.of("NOT_FOUND"));
			codes.put(command + " 409", List.of("LISTING_ARCHIVED", "CONCURRENT_MODIFICATION", "LISTING_STATE_CONFLICT"));
			codes.put(command + " 500", List.of("INTERNAL_ERROR"));
		}
		codes.put("pauseListing 400", List.of("VALIDATION_FAILED", "MALFORMED_REQUEST", "dataVersion", "reasonGroup",
				"note"));
		codes.put("takeDownListing 400", List.of("VALIDATION_FAILED", "MALFORMED_REQUEST", "dataVersion",
				"reasonGroup", "note"));
		codes.put("reinstateListing 400", List.of("VALIDATION_FAILED", "MALFORMED_REQUEST", "dataVersion", "note"));
		codes.put("pauseListing 403", List.of("FORBIDDEN", "SALE", "SALE_LEADER", "SALES_MANAGER", "ADMIN"));
		codes.put("resumeListing 403", List.of("FORBIDDEN", "SALE", "SALE_LEADER", "SALES_MANAGER", "ADMIN"));
		codes.put("takeDownListing 403", List.of("FORBIDDEN", "SALE", "SALE_LEADER", "SALES_MANAGER", "ADMIN",
				"LISTING_REVIEWER"));
		codes.put("reinstateListing 403", List.of("FORBIDDEN", "LISTING_REVIEWER", "ADMIN", "REVIEWER_NOT_INDEPENDENT",
				"reasons.AUTHOR", "reasons.ASSIGNED_SALE"));
		codes.put("getListingStops 403", List.of("FORBIDDEN", "SALE", "SALE_LEADER", "SALES_MANAGER", "ADMIN",
				"LISTING_REVIEWER"));
		codes.put("getListingStops 404", List.of("NOT_FOUND"));
		codes.put("getListingStops 500", List.of("INTERNAL_ERROR"));
		List<String> missing = new ArrayList<>();
		codes.forEach((answer, names) -> {
			String[] parts = answer.split(" ");
			String description = operation(parts[0]).path("responses").path(parts[1]).path("description").asString();
			names.stream().filter(name -> !description.contains(name)).forEach(name -> missing.add(answer + " " + name));
		});
		assertEquals(List.of(), missing);
	}

	@Test
	void schemas_requiredNullableAndClosed() {
		JsonNode schemas = contract.path("components").path("schemas");
		Map<String, List<String>> properties = new LinkedHashMap<>();
		Map<String, List<String>> required = new LinkedHashMap<>();
		Map<String, List<String>> nullable = new LinkedHashMap<>();
		for (String name : SCHEMAS) {
			JsonNode schema = schemas.path(name);
			properties.put(name, names(schema.path("properties")).stream().sorted().toList());
			List<String> requiredNow = new ArrayList<>();
			schema.path("required").forEach(field -> requiredNow.add(field.asString()));
			required.put(name, requiredNow.stream().sorted().toList());
			TreeSet<String> nullableNow = new TreeSet<>();
			schema.path("properties").properties().forEach(property -> {
				if (isNullable(property.getValue())) {
					nullableNow.add(property.getKey());
				}
			});
			nullable.put(name, List.copyOf(nullableNow));
		}
		Map<String, List<String>> expectedProperties = new LinkedHashMap<>();
		expectedProperties.put("ListingPauseRequest", List.of("dataVersion", "note", "reasonGroup"));
		expectedProperties.put("ListingResumptionRequest", List.of("dataVersion"));
		expectedProperties.put("ListingTakedownRequest", List.of("dataVersion", "note", "reasonGroup"));
		expectedProperties.put("ListingReinstatementRequest", List.of("dataVersion", "note"));
		expectedProperties.put("ListingStateChange", List.of("dataVersion", "listingId", "state",
				"wentLiveRevisionNo"));
		expectedProperties.put("ListingStops", List.of("approvedRevisionNo", "dataVersion", "listingId",
				"liveRevisionNo", "pause", "reinstateNotEligibleReasons", "state", "takedown", "viewerMayPause",
				"viewerMayReinstate", "viewerMayResume", "viewerMayTakeDown"));
		expectedProperties.put("ListingStopsPause", List.of("note", "pausedAt", "reasonGroup"));
		expectedProperties.put("ListingStopsTakedown", List.of("note", "reasonGroup", "stateBefore", "takenDownAt"));
		assertEquals(expectedProperties, properties);
		assertEquals(expectedProperties, required);
		Map<String, List<String>> expectedNullable = new LinkedHashMap<>();
		SCHEMAS.forEach(name -> expectedNullable.put(name, List.of()));
		expectedNullable.put("ListingStateChange", List.of("wentLiveRevisionNo"));
		expectedNullable.put("ListingStops", List.of("approvedRevisionNo", "liveRevisionNo", "pause", "takedown"));
		assertEquals(expectedNullable, nullable);

		// the nullable references are anyOf of the reference and null
		Map<String, String> nullableReferences = new LinkedHashMap<>();
		nullableReferences.put("ListingStops.pause", "#/components/schemas/ListingStopsPause");
		nullableReferences.put("ListingStops.takedown", "#/components/schemas/ListingStopsTakedown");
		Map<String, List<String>> options = new LinkedHashMap<>();
		Map<String, List<String>> expectedOptions = new LinkedHashMap<>();
		nullableReferences.forEach((key, reference) -> {
			List<String> foundOptions = new ArrayList<>();
			property(schemas, key).path("anyOf").forEach(option -> foundOptions.add(option.has("$ref")
					? option.path("$ref").asString() : option.path("type").asString()));
			options.put(key, foundOptions);
			expectedOptions.put(key, List.of(reference, "null"));
		});
		assertEquals(expectedOptions, options);

		// the closed lists
		Map<String, List<String>> closed = new LinkedHashMap<>();
		closed.put("ListingPauseRequest.reasonGroup", PAUSE_GROUPS);
		closed.put("ListingTakedownRequest.reasonGroup", TAKEDOWN_GROUPS);
		closed.put("ListingStateChange.state", List.of("UNPUBLISHED", "PUBLISHED", "PAUSED", "URGENTLY_UNPUBLISHED",
				"ARCHIVED"));
		closed.put("ListingStops.state", List.of("UNPUBLISHED", "PUBLISHED", "PAUSED", "URGENTLY_UNPUBLISHED",
				"ARCHIVED"));
		closed.put("ListingStops.reinstateNotEligibleReasons[]", List.of("NOT_A_REVIEWER", "AUTHOR", "ASSIGNED_SALE"));
		closed.put("ListingStopsPause.reasonGroup", PAUSE_GROUPS);
		closed.put("ListingStopsTakedown.reasonGroup", TAKEDOWN_GROUPS);
		closed.put("ListingStopsTakedown.stateBefore", List.of("UNPUBLISHED", "PUBLISHED", "PAUSED"));
		Map<String, List<String>> listed = new LinkedHashMap<>();
		for (String key : closed.keySet()) {
			JsonNode property = key.endsWith("[]") ? property(schemas, key.substring(0, key.length() - 2)).path("items")
					: property(schemas, key);
			List<String> values = new ArrayList<>();
			property.path("enum").forEach(value -> values.add(value.isNull() ? "null" : value.asString()));
			listed.put(key, values);
		}
		assertEquals(closed, listed);

		// the note's edge bound and the formats of the numbers
		Map<String, String> bounds = new LinkedHashMap<>();
		bounds.put("ListingPauseRequest.note", "4000");
		bounds.put("ListingTakedownRequest.note", "4000");
		bounds.put("ListingReinstatementRequest.note", "4000");
		Map<String, String> foundBounds = new LinkedHashMap<>();
		bounds.keySet().forEach(key -> foundBounds.put(key, property(schemas, key).path("maxLength").asString("")));
		assertEquals(bounds, foundBounds);
		Map<String, String> formats = new LinkedHashMap<>();
		for (String request : List.of("ListingPauseRequest", "ListingResumptionRequest", "ListingTakedownRequest",
				"ListingReinstatementRequest", "ListingStateChange", "ListingStops")) {
			formats.put(request + ".dataVersion", "int64");
		}
		formats.put("ListingStateChange.wentLiveRevisionNo", "int32");
		formats.put("ListingStops.liveRevisionNo", "int32");
		formats.put("ListingStops.approvedRevisionNo", "int32");
		Map<String, String> foundFormats = new LinkedHashMap<>();
		formats.keySet().forEach(key -> foundFormats.put(key, property(schemas, key).path("format").asString("")));
		assertEquals(formats, foundFormats);
	}

	private static JsonNode property(JsonNode schemas, String key) {
		String[] parts = key.split("\\.");
		return schemas.path(parts[0]).path("properties").path(parts[1]);
	}

	/** The reference of an answer's body, whatever media type springdoc writes it under. */
	private static String schemaRef(JsonNode answer) {
		String[] reference = {""};
		answer.path("content").properties().forEach(media -> {
			if (reference[0].isEmpty()) {
				reference[0] = media.getValue().path("schema").path("$ref").asString("");
			}
		});
		return reference[0];
	}

	private JsonNode operation(String operationId) {
		JsonNode[] found = {null};
		contract.path("paths").properties().forEach(entry -> entry.getValue().properties().forEach(operation -> {
			if (operationId.equals(operation.getValue().path("operationId").asString(""))) {
				found[0] = operation.getValue();
			}
		}));
		return found[0] == null ? JsonMapper.builder().build().missingNode() : found[0];
	}

	private List<String> operationsWithId(String operationId) {
		List<String> withTheId = new ArrayList<>();
		contract.path("paths").properties().forEach(entry -> entry.getValue().properties().forEach(operation -> {
			if (operationId.equals(operation.getValue().path("operationId").asString(""))) {
				withTheId.add(operation.getKey() + " " + entry.getKey());
			}
		}));
		return withTheId;
	}

	/** Nullable in OpenAPI 3.1: a type list with null, an anyOf with a null type, or a nullable flag. */
	private static boolean isNullable(JsonNode property) {
		boolean[] nullable = {property.path("nullable").asBoolean(false)};
		JsonNode type = property.path("type");
		if (type.isArray()) {
			type.forEach(option -> nullable[0] |= "null".equals(option.asString()));
		} else {
			nullable[0] |= "null".equals(type.asString(""));
		}
		property.path("anyOf").forEach(option -> nullable[0] |= "null".equals(option.path("type").asString("")));
		return nullable[0];
	}

	private static List<String> names(JsonNode node) {
		List<String> names = new ArrayList<>();
		node.properties().forEach(entry -> names.add(entry.getKey()));
		return names;
	}
}
