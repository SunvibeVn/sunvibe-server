package vn.sunvibe.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.server.PathContainer;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.util.pattern.PathPatternParser;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import vn.sunvibe.auth.core.infrastructure.security.ratelimit.RateLimitProperties;

/**
 * What the contract declares once for every operation (SV-249), read from {@code /v3/api-docs} on the H2 test profile
 * like {@code OpenApiContractShapesTest}, whose context it shares.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OpenApiDeclarationsTest {

	private static final String ERROR_RESPONSE = "{\"$ref\":\"#/components/schemas/ErrorResponse\"}";

	private static final AnonymousAuthenticationToken VISITOR = new AnonymousAuthenticationToken("test", "visitor",
			AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"));

	@Value("${local.server.port}")
	private int port;

	@Autowired
	private SecurityFilterChain chain;

	@Autowired
	private RateLimitProperties rateLimits;

	private String document;
	private JsonNode contract;

	@BeforeAll
	void readContract() throws Exception {
		try (HttpClient http = HttpClient.newHttpClient()) {
			URI address = URI.create("http://localhost:" + port + "/v3/api-docs");
			// The second read: springdoc keeps the document and used to write the server of the request into it again.
			http.send(HttpRequest.newBuilder(address).GET().build(), HttpResponse.BodyHandlers.discarding());
			HttpResponse<String> response = http.send(HttpRequest.newBuilder(address).GET().build(),
					HttpResponse.BodyHandlers.ofString());
			assertThat(response.statusCode()).isEqualTo(200);
			document = response.body();
			contract = JsonMapper.builder().build().readTree(document);
		}
	}

	@Test
	void info_namesTheApiAndTheVersionOfItsPaths() {
		assertThat(contract.path("info").path("title").asString()).isEqualTo("43space API");
		assertThat(contract.path("info").path("version").asString()).isEqualTo("v1");
		assertThat(contract.path("paths").propertyNames()).isNotEmpty().allMatch(path -> path.startsWith("/api/v1/"));
	}

	@Test
	void servers_theHostOfTheDocument_noMachineOfItsOwn() {
		assertThat(contract.path("servers").toString()).isEqualTo("[{\"url\":\"/\"}]");
		assertThat(document).doesNotContain("localhost");
	}

	@Test
	void errors_itemsAreTheEntriesTheServerSends() {
		JsonNode schemas = contract.path("components").path("schemas");
		JsonNode entry = schemas.path("ValidationError").path("properties");

		assertThat(schemas.path("ErrorResponse").path("properties").path("errors").path("items").toString())
				.isEqualTo("{\"$ref\":\"#/components/schemas/ValidationError\"}");
		assertThat(List.copyOf(entry.propertyNames())).containsExactlyInAnyOrder("field", "message", "allowedValues");
		assertThat(entry.path("field").path("type").asString()).isEqualTo("string");
		assertThat(entry.path("message").path("type").asString()).isEqualTo("string");
		assertThat(entry.path("allowedValues").path("items").path("type").asString()).isEqualTo("string");
	}

	/** One shape for every refusal (ADR-010, SV-431), so a client reads {@code code} as a text and in one way. */
	@Test
	void errors_everyAnswerIsTheSharedShape() {
		List<String> other = new ArrayList<>();
		answers((operation, status, answer) -> {
			if (status.charAt(0) >= '4' && (answer.path("content").isEmpty() || answer.path("content").valueStream()
					.anyMatch(form -> !form.path("schema").toString().equals(ERROR_RESPONSE)))) {
				other.add(operation + " " + status);
			}
		});

		assertThat(other).isEmpty();
	}

	/** The container refuses a query that it cannot read before any operation runs ({@code UnreadableParametersApiTest}). */
	@Test
	void queries_everyOperationThatTakesOne_namesTheRefusalOfAnUnreadableQuery() {
		List<String> silent = new ArrayList<>();
		int taking = 0;
		for (String path : contract.path("paths").propertyNames()) {
			for (String verb : contract.path("paths").path(path).propertyNames()) {
				JsonNode operation = contract.path("paths").path(path).path(verb);
				if (operation.path("parameters").valueStream().noneMatch(p -> "query".equals(p.path("in").asString()))) {
					continue;
				}
				taking++;
				String refusal = operation.path("responses").path("400").path("description").asString("");
				if (!refusal.contains("MALFORMED_REQUEST: the query cannot be read")) {
					silent.add(verb + " " + path);
				}
			}
		}
		assertThat(taking).isGreaterThan(10);
		assertThat(silent).isEmpty();
	}

	/**
	 * An answer that points to {@code Retry-After} declares the header, or a generated client does not know it (SV-490; for
	 * the operations of the public listing pages SV-505). No operation may give it in its text alone.
	 */
	@Test
	void retryAfter_namedInTheText_isADeclaredHeader() {
		JsonNode ownerForm = contract.path("paths").path("/api/v1/public/owner-intake-requests").path("post")
				.path("responses").path("429");

		assertThat(retryAfterInTheTextAlone(contract)).isEmpty();
		// The scan reads the text where this answer has it; without that it would find nothing anywhere
		assertThat(ownerForm.path("description").asString("")).contains("Retry-After");
		assertThat(ownerForm.path("headers").has("Retry-After")).isTrue();
	}

	/** The scan has no exception: the public listing pages are read like every other operation. */
	@ParameterizedTest
	@ValueSource(strings = { "/api/v1/public/listings/{code}", "/api/v1/staff/listings" })
	void retryAfter_inTheTextAlone_ofAnyOperation_isFound(String path) {
		JsonNode more = withAnswerNamingRetryAfter(contract, path, "put");

		assertThat(retryAfterInTheTextAlone(more)).contains("put " + path + " 429");
	}

	/** Each answer that names {@code Retry-After} in its text and declares no such header. */
	private static List<String> retryAfterInTheTextAlone(JsonNode contract) {
		List<String> silent = new ArrayList<>();
		contract.path("paths").properties().forEach(path -> path.getValue().properties().forEach(operation ->
				operation.getValue().path("responses").properties().stream()
						.filter(answer -> answer.getValue().path("description").asString("").contains("Retry-After"))
						.filter(answer -> !answer.getValue().path("headers").has("Retry-After"))
						.forEach(answer -> silent.add(operation.getKey() + " " + path.getKey() + " "
								+ answer.getKey()))));
		return silent;
	}

	/**
	 * {@code RateLimitFilter} answers every operation of its rules with 429 and {@code Retry-After}, so the contract says both
	 * there. That each rule limits a route is held by {@code RateLimitRulesRouteTest}.
	 */
	@Test
	void rateLimit_everyLimitedOperation_declaresThe429WithItsHeader() {
		List<String> limited = new ArrayList<>();
		List<String> silent = new ArrayList<>();
		contract.path("paths").properties().forEach(path -> path.getValue().properties().forEach(operation -> {
			if (isRateLimited(operation.getKey(), path.getKey())) {
				String name = operation.getKey() + " " + path.getKey();
				limited.add(name);
				if (!operation.getValue().path("responses").path("429").path("headers").has("Retry-After")) {
					silent.add(name);
				}
			}
		}));

		assertThat(limited).hasSizeGreaterThanOrEqualTo(rateLimits.rules().size());
		assertThat(silent).isEmpty();
	}

	/**
	 * The three operations whose 429 never has the header: the limits of the landlord's evidence and contact name no moment
	 * ({@code LandlordEvidenceApiPostgresTest} and {@code LandlordContactApiPostgresTest} hold the answers). The owner
	 * confirmation has it with RATE_LIMITED only: its OWNER_REQUEST_LIMIT has none
	 * ({@code OwnerConfirmationApiPostgresTest}), and its 429 text says so.
	 */
	@Test
	void retryAfter_every429_isDeclaredExceptWhereTheAnswerHasNone() {
		List<String> without = new ArrayList<>();
		answers((operation, status, answer) -> {
			if (status.equals("429") && !answer.path("headers").has("Retry-After")) {
				without.add(operation);
			}
		});

		assertThat(without).containsExactly("put /api/v1/staff/owner-leads/{leadId}/inventory-intake/landlord/contact",
				"put /api/v1/staff/owner-leads/{leadId}/inventory-intake/landlord-evidence",
				"post /api/v1/staff/owner-leads/{leadId}/inventory-intake/landlord/phone-release");
	}

	/** Asked with a sample path, as the filter sees a request. */
	private boolean isRateLimited(String verb, String path) {
		PathContainer sample = PathContainer.parsePath(path.replaceAll("\\{[^/]*}", "x"));
		return rateLimits.rules().stream().anyMatch(rule -> rule.method().equalsIgnoreCase(verb)
				&& PathPatternParser.defaultInstance.parse(rule.path()).matches(sample));
	}

	private interface AnswerReader {
		void read(String operation, String status, JsonNode answer);
	}

	private void answers(AnswerReader reader) {
		contract.path("paths").properties().forEach(path -> path.getValue().properties().forEach(operation ->
				operation.getValue().path("responses").properties().forEach(answer -> reader.read(
						operation.getKey() + " " + path.getKey(), answer.getKey(), answer.getValue()))));
	}

	/** A copy of the contract with one more operation whose 429 names the header in its text alone. */
	private static JsonNode withAnswerNamingRetryAfter(JsonNode contract, String path, String verb) {
		ObjectNode copy = ((ObjectNode) contract).deepCopy();
		ObjectNode paths = (ObjectNode) copy.get("paths");
		ObjectNode operations = paths.has(path) ? (ObjectNode) paths.get(path) : paths.putObject(path);
		operations.putObject(verb).putObject("responses").putObject("429")
				.put("description", "RATE_LIMITED: too many requests; the Retry-After header gives the seconds to wait");
		return copy;
	}

	/**
	 * The security chain is asked itself, with a visitor's request for every operation of the contract. An operation open to
	 * visitors declares nothing, except that refresh and logout name the refresh cookie. The chain is all this reads: a role
	 * asked by {@code @PreAuthorize} is held by {@code StaffRouteRoleTest}.
	 */
	@Test
	void security_bearerAuthExactlyWhereTheChainAsksForASignIn() {
		List<String> wrong = new ArrayList<>();
		Set<Boolean> answers = new HashSet<>();
		contract.path("paths").properties().forEach(path -> path.getValue().properties().forEach(operation -> {
			String verb = operation.getKey().toUpperCase(Locale.ROOT);
			boolean open = visitorPasses(verb, path.getKey().replaceAll("\\{[^/]*}", "x"));
			String declared = operation.getValue().path("security").toString();
			answers.add(open);
			String expected = !open ? "[{\"bearerAuth\":[]}]"
					: path.getKey().startsWith("/api/v1/auth/session/") ? "[{\"refreshCookie\":[]}]" : "";
			if (!declared.equals(expected)) {
				wrong.add(verb + " " + path.getKey() + (open ? " is open to visitors" : " needs a sign-in")
						+ " and declares " + (declared.isEmpty() ? "nothing" : declared));
			}
		}));

		assertThat(answers).as("operations with and without a sign-in were read").containsExactlyInAnyOrder(true, false);
		assertThat(wrong).as("The contract declares bearerAuth for exactly the operations the security chain asks a sign-in"
				+ " for (SV-249); OpenApiDeclarationConfig writes it outside its prefixes for visitors. An operation that needs a"
				+ " sign-in belongs outside these prefixes: move its path, and never open it in SecurityConfig to turn this test"
				+ " green. An operation its spec opens to visitors has a path under one of them, its own line in SecurityConfig"
				+ " and no @SecurityRequirement").isEmpty();
	}

	/** As {@code StaffRouteRoleTest} asks it; a request outside the chain passes, and so does one without an answer. */
	private boolean visitorPasses(String verb, String path) {
		MockHttpServletRequest request = new MockHttpServletRequest(verb, path);
		if (!chain.matches(request)) {
			return true;
		}
		AuthorizationFilter filter = chain.getFilters().stream().filter(AuthorizationFilter.class::isInstance)
				.map(AuthorizationFilter.class::cast).findFirst().orElseThrow();
		AuthorizationResult result = filter.getAuthorizationManager().authorize(() -> VISITOR, request);
		return result == null || result.isGranted();
	}
}
