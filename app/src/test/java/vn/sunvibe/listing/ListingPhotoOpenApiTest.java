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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRejectionReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;

/**
 * The photo operations and their schemas in the contract (listing-publish E06-S11 spec 4.1 to 4.7, E06-S13 spec 4): explicit
 * operationIds, the tag, exactly the answers the spec documents, {@code Retry-After} where it is sent, the raw body and
 * headers of the upload, and every property with its type, its values and whether it may be null. Read from
 * {@code /v3/api-docs} with the annotations of {@link ListingRevisionOpenApiTest}, so its context is reused.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingPhotoOpenApiTest {

	private static final String LISTING = "/api/v1/staff/listings/{listingId}";
	private static final String PHOTOS = LISTING + "/revisions/{revisionNo}/photos";
	private static final String PHOTO = PHOTOS + "/{photoId}";
	private static final String ARRANGEMENT = PHOTOS + "/arrangement";
	private static final String CONTENT = LISTING + "/photos/{photoId}/content";
	private static final String IMAGE = CONTENT + "/{variant}";
	private static final String PHOTOGRAPHERS = LISTING + "/photographers";
	private static final List<String> LABELS = Arrays.stream(SpaceLabel.values()).map(Enum::name).toList();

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
	void openApi_photoOperations_idsTagStatusesShapes() {
		Map<String, String> operations = new LinkedHashMap<>();
		operations.put("post " + PHOTOS, "createListingPhoto");
		operations.put("put " + CONTENT, "uploadListingPhotoContent");
		operations.put("delete " + PHOTO, "removeListingPhoto");
		operations.put("put " + ARRANGEMENT, "arrangeListingPhotos");
		operations.put("get " + PHOTOS, "getListingRevisionPhotos");
		operations.put("get " + IMAGE, "readListingPhotoContent");
		operations.put("get " + PHOTOGRAPHERS, "getListingPhotographers");
		Map<String, List<String>> answers = Map.of(
				"createListingPhoto",
				List.of("200", "201", "400", "401", "403", "404", "409", "413", "415", "422", "429", "503"),
				"uploadListingPhotoContent",
				List.of("202", "400", "401", "403", "404", "409", "413", "415", "422", "429", "503"),
				"removeListingPhoto", List.of("204", "400", "401", "403", "404", "409", "503"),
				"arrangeListingPhotos", List.of("204", "400", "401", "403", "404", "409", "413", "503"),
				"getListingRevisionPhotos", List.of("200", "401", "403", "404"),
				"readListingPhotoContent", List.of("200", "400", "401", "403", "404", "409", "429", "503"),
				"getListingPhotographers", List.of("200", "401", "403", "404"));
		Map<String, String> successes = Map.of(
				"createListingPhoto", "ListingPhotoItem",
				"uploadListingPhotoContent", "ListingPhotoItem",
				"getListingRevisionPhotos", "ListingRevisionPhotos",
				"getListingPhotographers", "ListingPhotographers");
		for (Map.Entry<String, String> expected : operations.entrySet()) {
			String[] key = expected.getKey().split(" ");
			String operationId = expected.getValue();
			JsonNode operation = contract.path("paths").path(key[1]).path(key[0]);
			assertEquals(operationId, operation.path("operationId").asString(), expected.getKey());
			assertEquals("[\"Listing\"]", operation.path("tags").toString(), operationId);
			assertEquals(List.of(expected.getKey()), operationsWithId(operationId));
			JsonNode responses = operation.path("responses");
			assertEquals(answers.get(operationId), names(responses).stream().sorted().toList(), operationId);
			for (String status : answers.get(operationId)) {
				JsonNode response = responses.path(status);
				if (status.equals("204")) {
					assertTrue(response.path("content").isMissingNode(), operationId + " " + response);
					continue;
				}
				if (operationId.equals("readListingPhotoContent") && status.equals("200")) {
					assertEquals(List.of("image/jpeg"), names(response.path("content")));
					assertEquals("string binary", shape(response.path("content").path("image/jpeg").path("schema")));
					continue;
				}
				String schema = status.startsWith("2") ? successes.get(operationId) : "ErrorResponse";
				assertEquals("#/components/schemas/" + schema, schemaRef(response), operationId + status);
				assertEquals(Set.of("429", "503").contains(status), response.path("headers").has("Retry-After"),
						operationId + status);
			}
		}
		assertEquals(Set.of("get", "post"), Set.copyOf(names(contract.path("paths").path(PHOTOS))));
		assertEquals(List.of("delete"), names(contract.path("paths").path(PHOTO)));
		assertEquals(List.of("put"), names(contract.path("paths").path(CONTENT)), "the source itself is never served");
		assertEquals(List.of("get"), names(contract.path("paths").path(IMAGE)));
	}

	@Test
	void openApi_photoAnswers_nameTheirCodes() {
		List<String> state = List.of("LISTING_ARCHIVED", "CONCURRENT_MODIFICATION", "REVISION_NOT_DRAFT");
		assertCodes("post", PHOTOS, "400", "VALIDATION_FAILED", "MALFORMED_REQUEST");
		assertCodes("post", PHOTOS, "409", state.toArray(String[]::new));
		assertCodes("post", PHOTOS, "409", "MEDIA_UPLOAD_DISABLED", "IDEMPOTENCY_KEY_REUSED", "ADVERTISING_RIGHT_OFF",
				"PHOTO_PERMISSION_OFF", "EXTERIOR_PERMISSION_OFF", "PHOTO_LIMIT_REACHED", "PHOTO_SAME_AS_SURVEY", "PHOTO_SAME_AS_OTHER_PROPERTY",
				"PHOTO_NOT_REUSABLE");
		assertCodes("post", PHOTOS, "413", "PAYLOAD_TOO_LARGE");
		assertCodes("post", PHOTOS, "415", "MALFORMED_REQUEST");
		assertCodes("post", PHOTOS, "422", "PHOTO_DETAILS_REFUSED", "capturedOn.IN_FUTURE", "capturedOn.TOO_EARLY",
				"photographerId.NOT_ACTIVE_STAFF", "caption.<RULE>");
		assertCodes("post", PHOTOS, "429", "RATE_LIMITED", "records");
		assertCodes("post", PHOTOS, "503", "MEDIA_INTAKE_PAUSED");

		assertCodes("put", CONTENT, "400", "MALFORMED_REQUEST", "Content-Length", "Content-Digest", "body");
		assertCodes("put", CONTENT, "409", state.toArray(String[]::new));
		assertCodes("put", CONTENT, "409", "MEDIA_UPLOAD_DISABLED", "MEDIA_CONTENT_ALREADY_RECEIVED",
				"MEDIA_UPLOAD_EXPIRED", "MEDIA_UPLOAD_IN_PROGRESS", "ADVERTISING_RIGHT_OFF", "PHOTO_PERMISSION_OFF",
				"EXTERIOR_PERMISSION_OFF", "PHOTO_SAME_AS_SURVEY", "PHOTO_SAME_AS_OTHER_PROPERTY", "PHOTO_NOT_REUSABLE");
		assertCodes("put", CONTENT, "413", "PAYLOAD_TOO_LARGE");
		assertCodes("put", CONTENT, "415", "MALFORMED_REQUEST", "Content-Type");
		assertCodes("put", CONTENT, "422", "PHOTO_DETAILS_REFUSED", "capturedOn.TOO_EARLY");
		assertCodes("put", CONTENT, "429", "RATE_LIMITED", "bodies");
		assertCodes("put", CONTENT, "503", "MEDIA_INTAKE_PAUSED", "MEDIA_SERVER_BUSY", "MEDIA_STORE_UNAVAILABLE");

		assertCodes("delete", PHOTO, "400", "VALIDATION_FAILED", "breaksRules");
		assertCodes("delete", PHOTO, "409", state.toArray(String[]::new));
		assertCodes("delete", PHOTO, "409", "MEDIA_UPLOAD_IN_PROGRESS");

		assertCodes("put", ARRANGEMENT, "400", "MALFORMED_REQUEST", "VALIDATION_FAILED", "photoIds", "coverPhotoId",
				"coverListed");
		assertCodes("put", ARRANGEMENT, "409", state.toArray(String[]::new));
		assertCodes("put", ARRANGEMENT, "409", "PHOTO_LIST_CHANGED");

		assertCodes("get", IMAGE, "400", "VALIDATION_FAILED", "variant");
		assertCodes("get", IMAGE, "409", "MEDIA_NOT_AVAILABLE");
		assertCodes("get", IMAGE, "429", "RATE_LIMITED", "concurrency", "budget");
		assertCodes("get", IMAGE, "503", "MEDIA_SERVING_DISABLED", "MEDIA_SERVER_BUSY", "MEDIA_STORE_UNAVAILABLE");
		for (String operation : List.of("post " + PHOTOS, "put " + CONTENT, "delete " + PHOTO, "put " + ARRANGEMENT,
				"get " + PHOTOS, "get " + IMAGE, "get " + PHOTOGRAPHERS)) {
			String[] key = operation.split(" ");
			assertCodes(key[0], key[1], "403", "FORBIDDEN");
			assertCodes(key[0], key[1], "404", "NOT_FOUND");
		}
	}

	@Test
	void openApi_contentPut_octetStreamBodyLengthAndDigestHeaders() {
		JsonNode put = contract.path("paths").path(CONTENT).path("put");

		JsonNode body = put.path("requestBody");
		assertTrue(body.path("required").asBoolean(), body.toString());
		assertEquals(List.of("application/octet-stream"), names(body.path("content")));
		JsonNode schema = body.path("content").path("application/octet-stream").path("schema");
		assertEquals("string", schema.path("type").asString());
		assertEquals("binary", schema.path("format").asString());
		Set<String> requiredHeaders = new TreeSet<>();
		put.path("parameters").forEach(parameter -> {
			if ("header".equals(parameter.path("in").asString()) && parameter.path("required").asBoolean()) {
				requiredHeaders.add(parameter.path("name").asString());
			}
		});
		assertEquals(Set.of("Content-Digest", "Content-Length"), requiredHeaders);

		assertEquals("#/components/schemas/ListingPhotoCreateRequest", contract.path("paths").path(PHOTOS).path("post")
				.path("requestBody").path("content").path("application/json").path("schema").path("$ref").asString());
	}

	/** E06-S13 spec 4.4: the one query parameter of the photo operations, a boolean that may be left out. */
	@Test
	void openApi_photoRemoval_breaksRulesOptionalBooleanFalse() {
		List<JsonNode> queries = new ArrayList<>();
		contract.path("paths").path(PHOTO).path("delete").path("parameters").forEach(parameter -> {
			if ("query".equals(parameter.path("in").asString())) {
				queries.add(parameter);
			}
		});

		assertEquals(1, queries.size(), queries.toString());
		JsonNode breaksRules = queries.getFirst();
		assertEquals("breaksRules", breaksRules.path("name").asString());
		assertFalse(breaksRules.path("required").asBoolean(), breaksRules.toString());
		assertEquals("boolean", shape(breaksRules.path("schema")));
		JsonNode byDefault = breaksRules.path("schema").path("default");
		assertTrue(byDefault.isBoolean() && !byDefault.asBoolean(), breaksRules.toString());
	}

	@Test
	void openApi_photoSchemas_typesEnumsNullability() {
		Map<String, String> request = new LinkedHashMap<>();
		request.put("uploadKey", "string");
		request.put("photographerId", "string");
		request.put("capturedOn", "string date");
		request.put("spaceLabel", "string");
		request.put("caption", "string null");
		request.put("takenAtUnit", "boolean");
		request.put("unitUnoccupied", "boolean");
		request.put("takenWhilePermitted", "boolean");
		request.put("sizeBytes", "integer int64");
		request.put("contentSha256", "string");
		assertSchema("ListingPhotoCreateRequest", request);
		assertSchema("ListingPhotoArrangementRequest",
				Map.of("photoIds", "array of string", "coverPhotoId", "string null"));

		Map<String, String> item = new LinkedHashMap<>();
		item.put("photoId", "string");
		item.put("status", "string");
		item.put("spaceLabel", "string");
		item.put("caption", "string null");
		item.put("capturedOn", "string date");
		item.put("photographerId", "string");
		item.put("photographerName", "string null");
		item.put("addedAt", "string date-time");
		item.put("uploadDeadline", "string null date-time");
		item.put("sizeBytes", "integer int64");
		item.put("rejectionReason", "string null");
		item.put("processingDelayed", "boolean");
		item.put("cover", "boolean");
		assertSchema("ListingPhotoItem", item);

		assertSchema("ListingRevisionPhotos", Map.of("revisionNo", "integer int32", "photos",
				"array of #/components/schemas/ListingPhotoItem", "consent", "#/components/schemas/ListingPhotoConsent",
				"limit", "integer int32", "mayUpload", "boolean", "intakePaused", "boolean", "servingEnabled", "boolean"));
		assertSchema("ListingPhotoConsent",
				Map.of("interior", "boolean", "exterior", "boolean", "advertisingAllowed", "boolean"));
		assertSchema("ListingPhotographers", Map.of("items", "array of #/components/schemas/ListingPhotographer"));
		assertSchema("ListingPhotographer", Map.of("userId", "string", "displayName", "string"));

		assertEquals(LABELS, enumOf("ListingPhotoCreateRequest", "spaceLabel"));
		assertEquals(LABELS, enumOf("ListingPhotoItem", "spaceLabel"));
		assertEquals(Arrays.stream(PhotoStatus.values()).map(Enum::name).toList(), enumOf("ListingPhotoItem", "status"));
		List<String> reasonsOrNull = new ArrayList<>();
		Arrays.stream(PhotoRejectionReason.values()).map(Enum::name).forEach(reasonsOrNull::add);
		reasonsOrNull.add("null");
		assertEquals(reasonsOrNull, enumOf("ListingPhotoItem", "rejectionReason"));
		JsonNode size = property("ListingPhotoCreateRequest", "sizeBytes");
		assertEquals(1, size.path("minimum").asLong(), size.toString());
		assertEquals(20_971_520, size.path("maximum").asLong(), size.toString());
	}

	private void assertCodes(String method, String path, String status, String... codes) {
		String description = contract.path("paths").path(path).path(method).path("responses").path(status)
				.path("description").asString();
		for (String code : codes) {
			assertTrue(description.contains(code), method + " " + path + " " + status + " " + code + ": " + description);
		}
	}

	/** Exactly these properties, all required; each as its type, {@code null} when it may be null, and its format. */
	private void assertSchema(String name, Map<String, String> expected) {
		JsonNode schema = contract.path("components").path("schemas").path(name);
		Map<String, String> found = new LinkedHashMap<>();
		schema.path("properties").properties().forEach(property -> found.put(property.getKey(), shape(property.getValue())));
		assertEquals(Map.copyOf(expected), Map.copyOf(found), name);
		Set<String> required = new TreeSet<>();
		schema.path("required").forEach(field -> required.add(field.asString()));
		assertEquals(new TreeSet<>(expected.keySet()), required, name);
		assertFalse(schema.has("allOf"), name);
	}

	private static String shape(JsonNode property) {
		if (property.has("$ref")) {
			return property.path("$ref").asString();
		}
		List<String> words = new ArrayList<>();
		if (property.path("type").isArray()) {
			property.path("type").forEach(type -> words.add(type.asString()));
		} else {
			words.add(property.path("type").asString());
		}
		if (words.equals(List.of("array"))) {
			return "array of " + shape(property.path("items"));
		}
		if (property.has("format")) {
			words.add(property.path("format").asString());
		}
		return String.join(" ", words);
	}

	private List<String> enumOf(String schema, String property) {
		List<String> values = new ArrayList<>();
		property(schema, property).path("enum").forEach(value -> values.add(value.isNull() ? "null" : value.asString()));
		return values;
	}

	private JsonNode property(String schema, String property) {
		return contract.path("components").path("schemas").path(schema).path("properties").path(property);
	}

	private List<String> operationsWithId(String operationId) {
		List<String> withTheId = new ArrayList<>();
		contract.path("paths").properties().forEach(entry -> entry.getValue().properties().forEach(operation -> {
			if (operationId.equals(operation.getValue().path("operationId").asString())) {
				withTheId.add(operation.getKey() + " " + entry.getKey());
			}
		}));
		return withTheId;
	}

	private static List<String> names(JsonNode node) {
		List<String> names = new ArrayList<>();
		node.properties().forEach(entry -> names.add(entry.getKey()));
		return names;
	}

	/** The schema of the one media type of an answer. */
	private static String schemaRef(JsonNode response) {
		List<JsonNode> contents = new ArrayList<>();
		response.path("content").forEach(contents::add);
		assertEquals(1, contents.size(), response.toString());
		return contents.get(0).path("schema").path("$ref").asString();
	}
}
