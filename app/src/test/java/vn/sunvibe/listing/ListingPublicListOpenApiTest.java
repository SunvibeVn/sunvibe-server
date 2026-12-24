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

/**
 * The public list in the contract (listing-search E07-S13 spec section 3, E07S13-D5 to D7, D12, D13): one operation,
 * {@code listPublicListings}, GET, tag {@code Public listing}, no {@code security} entry; the query {@code page}, an
 * integer from 1 to 50 with the default 1; the two optional header parameters of the web server; 200
 * {@code ListingPublicList} with the {@code Cache-Control} header, 400, 404, 429 and 500 as {@code ErrorResponse}. The
 * card's properties are exactly its required list, the sixteen names; {@code propertyType} and {@code wardType} list
 * null among their values as {@code ListingPublic}'s do; the rent and the fees refer to the staff schemas. Read from
 * {@code /v3/api-docs} with the annotations of {@link ListingPublicOpenApiTest}, so its context is reused.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingPublicListOpenApiTest {

	private static final String LIST_PATH = "/api/v1/public/listings";
	private static final List<String> CARD_PROPERTIES = List.of("areaSqm", "bathrooms", "bedrooms", "code",
			"flexibleHours", "lastConfirmedOn", "mandatoryFees", "monthlyRent", "noSharedLandlord", "petsAllowed",
			"propertyType", "provinceName", "title", "urlWords", "wardName", "wardType");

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

	/** E07S13-D5, D12, D13: one GET, its id, tag and parameters, no security entry, its five answers. */
	@Test
	void openApi_listPublicListings_operationParametersAnswers() {
		JsonNode path = contract.path("paths").path(LIST_PATH);
		assertEquals(List.of("get"), names(path));
		JsonNode operation = path.path("get");

		assertEquals("listPublicListings", operation.path("operationId").asString());
		assertEquals("[\"Public listing\"]", operation.path("tags").toString());
		assertFalse(operation.has("security"), operation.toString());
		List<String> parameters = new ArrayList<>();
		operation.path("parameters").forEach(parameter -> {
			JsonNode schema = parameter.path("schema");
			parameters.add(parameter.path("name").asString() + " " + parameter.path("in").asString() + " required "
					+ parameter.path("required").asBoolean(false) + " " + schema.path("type").asString() + " "
					+ schema.path("minimum").asString("-") + " " + schema.path("maximum").asString("-") + " "
					+ schema.path("default").asString("-"));
		});
		assertEquals(List.of("X-Sunvibe-Service-Key header required false string - - -",
				"X-Sunvibe-Visitor-Ip header required false string - - -", "page query required false integer 1 50 1",
				"province query required false string - - -", "rentFrom query required false integer 0 999999999999999 -",
				"rentTo query required false integer 0 999999999999999 -",
				"sort query required false string - - LATEST_CONFIRMED", "ward query required false array - - -"),
				parameters.stream().sorted().toList());
		JsonNode responses = operation.path("responses");
		assertEquals(List.of("200", "400", "404", "429", "500"), names(responses).stream().sorted().toList());
		List<String> refs = new ArrayList<>();
		for (String status : List.of("200", "400", "404", "429", "500")) {
			refs.add(status + " " + schemaRef(responses.path(status)));
		}
		assertEquals(List.of("200 #/components/schemas/ListingPublicList", "400 #/components/schemas/ErrorResponse",
				"404 #/components/schemas/ErrorResponse", "429 #/components/schemas/ErrorResponse",
				"500 #/components/schemas/ErrorResponse"), refs);
		List<String> withoutHeader = new ArrayList<>();
		for (String status : List.of("200", "400", "404", "500")) {
			if (!responses.path(status).path("headers").has("Cache-Control")) {
				withoutHeader.add(status);
			}
		}
		assertEquals(List.of(), withoutHeader, "answers without the Cache-Control header");
		assertEquals(List.of("VALIDATION_FAILED", "NOT_FOUND", "RATE_LIMITED", "INTERNAL_ERROR"), List.of(
				firstWord(responses.path("400")), firstWord(responses.path("404")), firstWord(responses.path("429")),
				firstWord(responses.path("500"))));
	}

	/**
	 * listing-search E07-S8 spec 4.1, 4.4 (S8-AC-7; E07S8-D7): {@code province} a string of the code's pattern;
	 * {@code ward} an array of such strings, at most 10, sent as {@code ward=a&ward=b}; {@code sort} the three orders in
	 * that order, the default {@code LATEST_CONFIRMED}; none required; the five answers as before. E07-S9 spec 4.1
	 * (S9-AC-6; E07S9-D1): {@code rentFrom} and {@code rentTo} 64-bit integers, neither required; the summary of 4.1; the
	 * 200 says what a lower rent above the upper one gives, and the 400 names both parameters.
	 */
	@Test
	void openApi_listPublicListings_filterParameters() {
		JsonNode operation = contract.path("paths").path(LIST_PATH).path("get");
		JsonNode province = parameter(operation, "province");
		JsonNode ward = parameter(operation, "ward");
		JsonNode sort = parameter(operation, "sort");

		assertEquals(List.of("query false string ^[0-9A-Za-z]{1,10}$",
						"query false array 10 string ^[0-9A-Za-z]{1,10}$ form true",
						"query false string [\"LATEST_CONFIRMED\",\"RENT_ASC\",\"RENT_DESC\"] LATEST_CONFIRMED"),
				List.of(province.path("in").asString() + " " + province.path("required").asBoolean(false) + " "
								+ province.path("schema").path("type").asString() + " "
								+ province.path("schema").path("pattern").asString(),
						ward.path("in").asString() + " " + ward.path("required").asBoolean(false) + " "
								+ ward.path("schema").path("type").asString() + " "
								+ ward.path("schema").path("maxItems").asString() + " "
								+ ward.path("schema").path("items").path("type").asString() + " "
								+ ward.path("schema").path("items").path("pattern").asString() + " "
								+ ward.path("style").asString("form") + " " + ward.path("explode").asBoolean(true),
						sort.path("in").asString() + " " + sort.path("required").asBoolean(false) + " "
								+ sort.path("schema").path("type").asString() + " "
								+ sort.path("schema").path("enum").toString() + " "
								+ sort.path("schema").path("default").asString()));
		assertEquals(List.of("200", "400", "404", "429", "500"),
				names(operation.path("responses")).stream().sorted().toList());
		assertEquals("One page of the shown listings, filtered by place and rent, in one of three orders",
				operation.path("summary").asString());
		for (String name : List.of("rentFrom", "rentTo")) {
			JsonNode rent = parameter(operation, name);
			JsonNode schema = rent.path("schema");
			assertEquals("query false integer int64 0 999999999999999", rent.path("in").asString() + " "
					+ rent.path("required").asBoolean(false) + " " + schema.path("type").asString() + " "
					+ schema.path("format").asString() + " " + schema.path("minimum").asString() + " "
					+ schema.path("maximum").asString(), name);
		}
		String shown = operation.path("responses").path("200").path("description").asString();
		assertTrue(shown.contains("rentFrom above rentTo matches nothing"), shown);
		String refused = operation.path("responses").path("400").path("description").asString();
		assertTrue(refused.contains("(page, province, ward, rentFrom, rentTo or sort)"), refused);
	}

	/**
	 * E07S13-D6, D7: the card's properties are exactly its required list; nullable exactly the type and the catalog's
	 * names and kind; the rent and fees by reference; the list's cards at most 20 and its count from 0 to 1,000. E07-S9
	 * spec 4.1, 4.2 (S9-AC-6; E07S9-D5; SV-391 item 1): the three conditions are booleans, and the cards come in the order
	 * asked for.
	 */
	@Test
	void openApi_listingPublicCard_exactRequiredKeys() {
		JsonNode schemas = contract.path("components").path("schemas");
		JsonNode card = schemas.path("ListingPublicCard");
		JsonNode properties = card.path("properties");

		assertEquals(CARD_PROPERTIES, names(properties).stream().sorted().toList());
		assertEquals(CARD_PROPERTIES, requiredOf(card));
		Set<String> nullable = new TreeSet<>();
		properties.properties().forEach(property -> {
			if (isNullable(property.getValue())) {
				nullable.add(property.getKey());
			}
		});
		assertEquals(new TreeSet<>(Set.of("propertyType", "provinceName", "wardName", "wardType")), nullable);
		JsonNode detail = schemas.path("ListingPublic").path("properties");
		assertEquals(List.of(detail.path("propertyType").path("enum").toString(),
						detail.path("wardType").path("enum").toString(), "^([a-z0-9]+(-[a-z0-9]+)*)?$"),
				List.of(properties.path("propertyType").path("enum").toString(),
						properties.path("wardType").path("enum").toString(),
						properties.path("urlWords").path("pattern").asString()));
		assertEquals(List.of("#/components/schemas/ListingRent", "array", "#/components/schemas/ListingFee", "date"),
				List.of(properties.path("monthlyRent").path("$ref").asString(),
						properties.path("mandatoryFees").path("type").asString(),
						properties.path("mandatoryFees").path("items").path("$ref").asString(),
						properties.path("lastConfirmedOn").path("format").asString()));
		assertEquals(List.of("boolean", "boolean", "boolean"),
				List.of(properties.path("noSharedLandlord").path("type").asString(),
						properties.path("flexibleHours").path("type").asString(),
						properties.path("petsAllowed").path("type").asString()));
		JsonNode list = schemas.path("ListingPublicList");
		JsonNode listProperties = list.path("properties");
		assertEquals(List.of("cards", "count", "countCapped", "hasNext"), names(listProperties).stream().sorted().toList());
		assertEquals(List.of("cards", "count", "countCapped", "hasNext"), requiredOf(list));
		assertEquals(List.of("20", "#/components/schemas/ListingPublicCard", "0", "1000", "boolean", "boolean"),
				List.of(listProperties.path("cards").path("maxItems").asString(),
						listProperties.path("cards").path("items").path("$ref").asString(),
						listProperties.path("count").path("minimum").asString(),
						listProperties.path("count").path("maximum").asString(),
						listProperties.path("countCapped").path("type").asString(),
						listProperties.path("hasNext").path("type").asString()));
		assertEquals("The page's cards, 0 to 20, in the order asked for",
				listProperties.path("cards").path("description").asString());
	}

	/** The operation's one parameter of that name, or a missing node. */
	private static JsonNode parameter(JsonNode operation, String name) {
		JsonNode[] found = {operation.path("parameters").path(Integer.MAX_VALUE)};
		operation.path("parameters").forEach(parameter -> {
			if (name.equals(parameter.path("name").asString())) {
				found[0] = parameter;
			}
		});
		return found[0];
	}

	private static String firstWord(JsonNode answer) {
		return answer.path("description").asString().split("[ :]")[0];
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

	private static List<String> requiredOf(JsonNode schema) {
		List<String> required = new ArrayList<>();
		schema.path("required").forEach(field -> required.add(field.asString()));
		return required.stream().sorted().toList();
	}

	private static List<String> names(JsonNode node) {
		List<String> names = new ArrayList<>();
		node.properties().forEach(entry -> names.add(entry.getKey()));
		return names;
	}
}
