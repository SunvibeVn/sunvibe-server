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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.test.context.ActiveProfiles;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the contract declares once for every operation (SV-249), read from {@code /v3/api-docs} on the H2 test profile
 * like {@code OpenApiContractShapesTest}, whose context it shares.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OpenApiDeclarationsTest {

	private static final AnonymousAuthenticationToken VISITOR = new AnonymousAuthenticationToken("test", "visitor",
			AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"));

	@Value("${local.server.port}")
	private int port;

	@Autowired
	private SecurityFilterChain chain;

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

	/**
	 * The security chain is asked itself, with a visitor's request for every operation of the contract. An operation
	 * open to visitors may name the refresh cookie, never the access token.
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
			if (open ? declared.contains("bearerAuth") : !declared.equals("[{\"bearerAuth\":[]}]")) {
				wrong.add(verb + " " + path.getKey() + (open ? " is open to visitors" : " needs a sign-in")
						+ " and declares " + (declared.isEmpty() ? "nothing" : declared));
			}
		}));

		assertThat(answers).as("operations with and without a sign-in were read").containsExactlyInAnyOrder(true, false);
		assertThat(wrong).as("The contract declares bearerAuth for exactly the operations the security chain asks a sign-in"
				+ " for (SV-249). OpenApiDeclarationConfig writes it, except under its prefixes for visitors: open a path"
				+ " to visitors in SecurityConfig, under one of these prefixes, and leave @SecurityRequirement off the"
				+ " controller. A test of one operation expects [{\"bearerAuth\":[]}] for a staff operation and no"
				+ " security for a public one").isEmpty();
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
