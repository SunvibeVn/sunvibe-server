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
 * The archive command and the archive read in the contract (listing-publish E06-S9 spec sections 4.1, 4.2, E06S9-D2,
 * D3, D12; ST-15 archive half), read as {@link ListingStopOpenApiTest} reads the stop operations: explicit operationIds,
 * the tag, each answer's status and the codes and roles its description names, the bodies by reference; every property
 * required, only those the server can send null nullable, every closed list listed, the note's edge bound. The two
 * operations declare no security of their own, as every staff operation of the module (the chain requires the Bearer
 * token). Read from {@code /v3/api-docs} with the annotations of {@link ListingPublicationOpenApiTest}, so its context
 * is reused.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingArchiveOpenApiTest {

	private static final String BASE = "/api/v1/staff/listings/{listingId}";
	private static final List<String> ARCHIVE_FIELDS = List.of("archived", "archivedAt", "bySystem", "note",
			"reasonGroup", "stateBefore", "viewerMayArchive");
	/** Spec 4.3, 4.4: the six schemas of the takedown reads and their properties, sorted. */
	private static final Map<String, List<String>> TAKEDOWN_FIELDS = takedownFields();

	private static Map<String, List<String>> takedownFields() {
		Map<String, List<String>> fields = new LinkedHashMap<>();
		fields.put("ListingTakedownMarks", List.of("count", "detailsShown", "marks"));
		fields.put("ListingTakedownMark", List.of("listingCode", "note", "reasonGroup", "takenDownAt",
				"takenDownByName"));
		fields.put("ListingEarlierListings", List.of("earlier", "hasMoreEarlier", "hasMoreOtherUnits", "otherUnits"));
		fields.put("ListingEarlierListing", List.of("archive", "code", "moreTakedowns", "state", "takedowns",
				"unitCode"));
		fields.put("ListingEarlierArchive", List.of("archivedAt", "reasonGroup"));
		fields.put("ListingEarlierTakedown", List.of("markHandled", "note", "reasonGroup", "reinstated", "takenDownAt",
				"takenDownByName"));
		return fields;
	}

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

	/** Spec 4.1, 4.2: the ids, the tag, no security of their own, the statuses, the bodies and the codes named. */
	@Test
	void archiveOperations_idsTagSecurityStatuses() {
		Map<String, List<String>> found = new LinkedHashMap<>();
		found.put("archiveListing", operationsWithId("archiveListing"));
		found.put("getListingArchive", operationsWithId("getListingArchive"));
		assertEquals(Map.of("archiveListing", List.of("post " + BASE + "/archive"), "getListingArchive",
				List.of("get " + BASE + "/archive")), found);

		Map<String, List<String>> statuses = new LinkedHashMap<>();
		Map<String, String> successes = new LinkedHashMap<>();
		Map<String, String> bodies = new LinkedHashMap<>();
		List<String> wrong = new ArrayList<>();
		for (String operationId : List.of("archiveListing", "getListingArchive")) {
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
		assertEquals(Map.of("archiveListing", List.of("200", "400", "401", "403", "404", "409", "500"),
				"getListingArchive", List.of("200", "401", "403", "404", "500")), statuses);
		assertEquals(Map.of("archiveListing", "#/components/schemas/ListingStateChange", "getListingArchive",
				"#/components/schemas/ListingArchive"), successes);
		assertEquals(Map.of("archiveListing", "#/components/schemas/ListingArchiveRequest", "getListingArchive", ""),
				bodies);

		Map<String, List<String>> codes = new LinkedHashMap<>();
		codes.put("archiveListing 400", List.of("VALIDATION_FAILED", "MALFORMED_REQUEST", "dataVersion", "reasonGroup",
				"note"));
		codes.put("archiveListing 404", List.of("NOT_FOUND"));
		codes.put("archiveListing 409", List.of("LISTING_ARCHIVED", "CONCURRENT_MODIFICATION"));
		codes.put("archiveListing 500", List.of("INTERNAL_ERROR"));
		codes.put("getListingArchive 404", List.of("NOT_FOUND"));
		codes.put("getListingArchive 500", List.of("INTERNAL_ERROR"));
		assertEquals(List.of(), missing(codes));
	}

	/** E06S9-D2: each 403 names the roles its gate admits; the reviewer does not archive. */
	@Test
	void archiveOperations_403NamesRoles() {
		Map<String, List<String>> codes = new LinkedHashMap<>();
		codes.put("archiveListing 403", List.of("FORBIDDEN", "SALE", "SALE_LEADER", "SALES_MANAGER", "ADMIN"));
		codes.put("getListingArchive 403", List.of("FORBIDDEN", "SALE", "SALE_LEADER", "SALES_MANAGER", "ADMIN",
				"LISTING_REVIEWER"));

		assertEquals(List.of(), missing(codes));
		assertEquals(false, operation("archiveListing").path("responses").path("403").path("description").asString()
				.contains("LISTING_REVIEWER"));
	}

	/** Spec 4.1, 4.2: required and nullable fields, the closed lists with null where nullable, the bounds and formats. */
	@Test
	void archiveSchemas_requiredNullableClosedLists() {
		JsonNode schemas = contract.path("components").path("schemas");
		Map<String, List<String>> properties = new LinkedHashMap<>();
		Map<String, List<String>> required = new LinkedHashMap<>();
		Map<String, List<String>> nullable = new LinkedHashMap<>();
		for (String name : List.of("ListingArchiveRequest", "ListingArchive")) {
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
		assertEquals(Map.of("ListingArchiveRequest", List.of("dataVersion", "note", "reasonGroup"), "ListingArchive",
				ARCHIVE_FIELDS), properties);
		assertEquals(Map.of("ListingArchiveRequest", List.of("dataVersion", "reasonGroup"), "ListingArchive",
				ARCHIVE_FIELDS), required);
		assertEquals(Map.of("ListingArchiveRequest", List.of("note"), "ListingArchive", List.of("archivedAt",
				"bySystem", "note", "reasonGroup", "stateBefore")), nullable);

		Map<String, List<String>> closed = new LinkedHashMap<>();
		closed.put("ListingArchiveRequest.reasonGroup", List.of("UNIT_LET", "CREATED_IN_ERROR", "ADVERTISING_ENDED",
				"OTHER"));
		closed.put("ListingArchive.reasonGroup", List.of("UNIT_LET", "CREATED_IN_ERROR", "ADVERTISING_ENDED", "OTHER",
				"AGREEMENT_ENDED", "null"));
		closed.put("ListingArchive.stateBefore", List.of("UNPUBLISHED", "PUBLISHED", "PAUSED", "URGENTLY_UNPUBLISHED",
				"null"));
		Map<String, List<String>> listed = new LinkedHashMap<>();
		for (String key : closed.keySet()) {
			List<String> values = new ArrayList<>();
			property(schemas, key).path("enum").forEach(value -> values.add(value.isNull() ? "null" : value.asString()));
			listed.put(key, values);
		}
		assertEquals(closed, listed);

		Map<String, String> found = new LinkedHashMap<>();
		found.put("ListingArchiveRequest.note maxLength", property(schemas, "ListingArchiveRequest.note")
				.path("maxLength").asString(""));
		found.put("ListingArchiveRequest.dataVersion format", property(schemas, "ListingArchiveRequest.dataVersion")
				.path("format").asString(""));
		found.put("ListingArchive.archivedAt format", property(schemas, "ListingArchive.archivedAt").path("format")
				.asString(""));
		assertEquals(Map.of("ListingArchiveRequest.note maxLength", "4000", "ListingArchiveRequest.dataVersion format",
				"int64", "ListingArchive.archivedAt format", "date-time"), found);
	}

	/** Spec 4.2: the answer's seven properties, so no user, listing or agreement id; red while the schema is missing. */
	@Test
	void archiveAnswer_noUserListingOrAgreementId() {
		assertEquals(ARCHIVE_FIELDS, names(contract.path("components").path("schemas").path("ListingArchive")
				.path("properties")).stream().sorted().toList());
	}

	/** Spec 4.3, 4.4: the two takedown reads: ids, the tag, no security of their own, the statuses and the bodies. */
	@Test
	void takedownOperations_idsTagSecurityStatuses() {
		Map<String, List<String>> found = new LinkedHashMap<>();
		found.put("getListingTakedownMarks", operationsWithId("getListingTakedownMarks"));
		found.put("getListingEarlierListings", operationsWithId("getListingEarlierListings"));
		assertEquals(Map.of("getListingTakedownMarks", List.of("get " + BASE + "/takedown-marks"),
				"getListingEarlierListings", List.of("get " + BASE + "/earlier-listings")), found);

		Map<String, List<String>> statuses = new LinkedHashMap<>();
		Map<String, String> successes = new LinkedHashMap<>();
		List<String> wrong = new ArrayList<>();
		for (String operationId : List.of("getListingTakedownMarks", "getListingEarlierListings")) {
			JsonNode operation = operation(operationId);
			if (!"[\"Listing\"]".equals(operation.path("tags").toString())) {
				wrong.add(operationId + " tags " + operation.path("tags"));
			}
			if (!"[{\"bearerAuth\":[]}]".equals(operation.path("security").toString())) {
				wrong.add(operationId + " security " + operation.path("security"));
			}
			if (operation.has("requestBody")) {
				wrong.add(operationId + " requestBody");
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
		}
		assertEquals(List.of(), wrong);
		List<String> readStatuses = List.of("200", "401", "403", "404", "500");
		assertEquals(Map.of("getListingTakedownMarks", readStatuses, "getListingEarlierListings", readStatuses),
				statuses);
		assertEquals(Map.of("getListingTakedownMarks", "#/components/schemas/ListingTakedownMarks",
				"getListingEarlierListings", "#/components/schemas/ListingEarlierListings"), successes);
		Map<String, List<String>> codes = new LinkedHashMap<>();
		codes.put("getListingTakedownMarks 404", List.of("NOT_FOUND"));
		codes.put("getListingTakedownMarks 500", List.of("INTERNAL_ERROR"));
		codes.put("getListingEarlierListings 404", List.of("NOT_FOUND"));
		codes.put("getListingEarlierListings 500", List.of("INTERNAL_ERROR"));
		assertEquals(List.of(), missing(codes));
	}

	/** E06S9-D2: the marks read admits the five roles of the listing read; the earlier listings the four reviewers. */
	@Test
	void takedownOperations_403NamesRoles() {
		Map<String, List<String>> codes = new LinkedHashMap<>();
		codes.put("getListingTakedownMarks 403", List.of("FORBIDDEN", "SALE", "SALE_LEADER", "SALES_MANAGER", "ADMIN",
				"LISTING_REVIEWER"));
		codes.put("getListingEarlierListings 403", List.of("FORBIDDEN", "SALE_LEADER", "SALES_MANAGER", "ADMIN",
				"LISTING_REVIEWER"));

		assertEquals(List.of(), missing(codes));
		assertEquals(false, operation("getListingEarlierListings").path("responses").path("403").path("description")
				.asString().contains("SALE,"));
	}

	/** Spec 4.3, 4.4: every property required, the nullable ones, the closed lists with null where nullable. */
	@Test
	void takedownSchemas_requiredNullableClosedLists() {
		JsonNode schemas = contract.path("components").path("schemas");
		Map<String, List<String>> required = new LinkedHashMap<>();
		Map<String, List<String>> nullable = new LinkedHashMap<>();
		for (String name : TAKEDOWN_FIELDS.keySet()) {
			List<String> requiredNow = new ArrayList<>();
			schemas.path(name).path("required").forEach(field -> requiredNow.add(field.asString()));
			required.put(name, requiredNow.stream().sorted().toList());
			TreeSet<String> nullableNow = new TreeSet<>();
			schemas.path(name).path("properties").properties().forEach(property -> {
				if (isNullable(property.getValue())) {
					nullableNow.add(property.getKey());
				}
			});
			nullable.put(name, List.copyOf(nullableNow));
		}
		assertEquals(TAKEDOWN_FIELDS, required);
		Map<String, List<String>> expectedNullable = new LinkedHashMap<>();
		expectedNullable.put("ListingTakedownMarks", List.of());
		expectedNullable.put("ListingTakedownMark", List.of("takenDownByName"));
		expectedNullable.put("ListingEarlierListings", List.of());
		expectedNullable.put("ListingEarlierListing", List.of("archive", "unitCode"));
		expectedNullable.put("ListingEarlierArchive", List.of("archivedAt", "reasonGroup"));
		expectedNullable.put("ListingEarlierTakedown", List.of("takenDownByName"));
		assertEquals(expectedNullable, nullable);

		List<String> takedownGroups = List.of("SUSPECTED_FRAUD", "COMPLAINT", "SERIOUS_DATA_ERROR",
				"OWNER_URGENT_REPORT");
		Map<String, List<String>> closed = new LinkedHashMap<>();
		closed.put("ListingTakedownMark.reasonGroup", takedownGroups);
		closed.put("ListingEarlierTakedown.reasonGroup", takedownGroups);
		closed.put("ListingEarlierListing.state", List.of("UNPUBLISHED", "PUBLISHED", "PAUSED", "URGENTLY_UNPUBLISHED",
				"ARCHIVED"));
		closed.put("ListingEarlierArchive.reasonGroup", List.of("UNIT_LET", "CREATED_IN_ERROR", "ADVERTISING_ENDED",
				"OTHER", "AGREEMENT_ENDED", "null"));
		Map<String, List<String>> listed = new LinkedHashMap<>();
		for (String key : closed.keySet()) {
			List<String> values = new ArrayList<>();
			property(schemas, key).path("enum").forEach(value -> values.add(value.isNull() ? "null" : value.asString()));
			listed.put(key, values);
		}
		assertEquals(closed, listed);
	}

	/** Spec 4.3, 4.4: each of the six schemas holds its listed properties, so no id but the public codes. */
	@Test
	void takedownAnswers_noUserListingOrAgreementId() {
		JsonNode schemas = contract.path("components").path("schemas");
		Map<String, List<String>> properties = new LinkedHashMap<>();
		TAKEDOWN_FIELDS.keySet().forEach(name -> properties.put(name, names(schemas.path(name).path("properties"))
				.stream().sorted().toList()));

		assertEquals(TAKEDOWN_FIELDS, properties);
	}

	/** The codes and roles a description does not name, as "operation status name". */
	private List<String> missing(Map<String, List<String>> codes) {
		List<String> missing = new ArrayList<>();
		codes.forEach((answer, names) -> {
			String[] parts = answer.split(" ");
			String description = operation(parts[0]).path("responses").path(parts[1]).path("description").asString("");
			names.stream().filter(name -> !description.contains(name)).forEach(name -> missing.add(answer + " " + name));
		});
		return missing;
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
