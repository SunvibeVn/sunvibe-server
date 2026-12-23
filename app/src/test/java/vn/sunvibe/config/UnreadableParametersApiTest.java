package vn.sunvibe.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.RawHttp;
import vn.sunvibe.RawHttp.Answer;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.MediaApiTestBase;

/**
 * A request whose parameters cannot be read, in the query or in the path, answers 400 in every module, and neither the
 * answer nor a log line holds a name or a value of a parameter. Real HTTP: the container reads the parameters. The
 * context of the survey media tests, where the inventory intake is on.
 */
@ExtendWith(OutputCaptureExtension.class)
class UnreadableParametersApiTest extends MediaApiTestBase {

	private static final String ORIGIN = "http://localhost:3000";
	private static final String MARKER = "zqmarker";
	/** More parameters than the container takes, and short enough for its limit of the request line. */
	private static final String TOO_MANY = "a&".repeat(1001);

	@Value("${local.server.port}")
	private int port;

	@Autowired
	private UserDomainRepository userRepository;

	@Autowired
	private BCryptPasswordEncoder passwordEncoder;

	@Autowired
	private IdGenerator<String> ulidGenerator;

	@Autowired
	private JdbcTemplate jdbc;

	private AcquisitionApiTestSupport api;
	private TestUser sale;
	private TestUser admin;

	@BeforeAll
	void users() throws Exception {
		api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder, ulidGenerator);
		sale = api.logIn(api.createUser(UserStatus.ACTIVE, "SALE"));
		admin = api.logIn(api.createUser(UserStatus.ACTIVE, "ADMIN"));
	}

	@AfterAll
	void deleteUsers() {
		AcquisitionApiTestSupport.deleteUsers(jdbc, List.of(sale.userId(), admin.userId()));
	}

	/** One path per exception handler that an operation with query parameters falls to. */
	static Stream<Arguments> paths() {
		return Stream.of(
				Arguments.of("/api/v1/staff/owner-leads", "acquisition"),
				Arguments.of("/api/v1/staff/survey-appointments", "survey"),
				Arguments.of("/api/v1/staff/inventory-cases", "the global handler"),
				Arguments.of("/api/v1/staff/brokerage-agreements", "brokerage"),
				Arguments.of("/api/v1/staff/listings", "listing"),
				Arguments.of("/api/v1/public/listings", "listing, public"));
	}

	@ParameterizedTest(name = "{1}")
	@MethodSource("paths")
	void unreadableParameters_answer400AndAreNotLogged(String path, String handler, CapturedOutput output)
			throws Exception {
		assertEquals(200, get(path + "?page=1&" + MARKER + "=a").status(), "readable parameters");

		for (String query : List.of(MARKER + "name=%zz" + MARKER + "value", "%zz" + MARKER + "=1", "page=1%",
				"=" + MARKER, TOO_MANY)) {
			Answer answer = get(path + "?" + query);
			String about = query.substring(0, Math.min(40, query.length()));

			assertRefusal(answer, about);
			assertEquals(ORIGIN, answer.header("Access-Control-Allow-Origin"), about);
		}

		assertNothingLogged(output);
	}

	/** Nothing changes where nothing reads the parameters: an operation without any, and a call without a token. */
	@Test
	void parametersNobodyReads_keepTheAnswer() throws Exception {
		String query = "?" + MARKER + "=%zz";

		assertEquals(200, get("/api/v1/public/provinces" + query).status());
		assertEquals(401, RawHttp.send(port, "GET", "/api/v1/staff/owner-leads" + query, List.of(), null).status());
	}

	/**
	 * The health endpoint reads every parameter, without a token: the container refuses the first query and the firewall
	 * the second.
	 */
	@Test
	void unreadableParametersOfTheHealthPath_answer400AndAreNotLogged(CapturedOutput output) throws Exception {
		assertEquals(200, get("/actuator/health?" + MARKER + "=a").status(), "readable parameters");

		for (String query : List.of(MARKER + "=%zz", "a%0A" + MARKER + "=1")) {
			assertRefusal(get("/actuator/health?" + query), query);
		}

		assertNothingLogged(output);
	}

	/** On an operation, on an open path and on a path that does not exist, whatever the token. */
	@Test
	void unreadablePathParameter_answers400AndIsNotLogged(CapturedOutput output) throws Exception {
		for (String path : List.of("/api/v1/staff/owner-leads", "/actuator/health", "/no-such-path")) {
			for (String parameter : List.of(";%zz" + MARKER, ";" + MARKER + "=%", ";a=1;" + MARKER + "=%f",
					";" + MARKER.repeat(500) + "%zz")) {
				String about = path + parameter.substring(0, Math.min(20, parameter.length()));

				assertRefusal(get(path + parameter), about);
				assertRefusal(RawHttp.send(port, "GET", path + parameter,
						List.of("X-Correlation-Id: corr-12345678"), null), about);
			}
		}

		assertNothingLogged(output);
	}

	/** The container's error page reads nothing of the request, so what the container refuses itself keeps its status. */
	@Test
	void refusalOfTheContainerItself_keepsItsStatusAndIsNotLogged(CapturedOutput output) throws Exception {
		String charset = "Content-Type: application/json;charset=\"" + MARKER + " q\"";

		assertRefusal(get("/no-such-path;=%zz" + MARKER), "a parameter without a name");
		assertRefusal(get("/api/v1/staff/owner-leads;%20=%zz" + MARKER), "a blank name");
		for (String path : List.of("/WEB-INF/x", "/WEB-INF/x;%zz" + MARKER)) {
			assertContainerRefusal(404, "NOT_FOUND", RawHttp.send(port, "GET", path, List.of(charset), null));
		}
		for (String path : List.of("/x", "/x;%zz" + MARKER)) {
			assertContainerRefusal(405, "METHOD_NOT_ALLOWED", RawHttp.send(port, "TRACE", path, List.of(charset), null));
		}

		assertNothingLogged(output);
	}

	/** The error answer has one form, whatever form the request accepts. */
	@Test
	void refusal_isTheSameForEveryAccept(CapturedOutput output) throws Exception {
		for (String accept : List.of("text/html", "image/png", MARKER)) {
			List<String> headers = List.of("Accept: " + accept, "X-Correlation-Id: corr-12345678");

			assertRefusal(RawHttp.send(port, "GET", "/api/v1/public/listings?" + MARKER + "=%zz", headers, null), accept);
			assertContainerRefusal(404, "NOT_FOUND", RawHttp.send(port, "GET", "/WEB-INF/x", headers, null));
		}

		assertNothingLogged(output);
	}

	private Answer get(String path) throws Exception {
		List<String> headers = new ArrayList<>(List.of("Origin: " + ORIGIN, "X-Correlation-Id: corr-12345678"));
		if (!path.contains("/public/")) {
			TestUser caller = path.contains("inventory-cases") ? admin : sale;
			headers.add("Authorization: Bearer " + caller.secret());
		}
		return RawHttp.send(port, "GET", path, headers, null);
	}

	private void assertRefusal(Answer answer, String about) {
		assertEquals(400, answer.status(), about);
		assertThat(answer.body()).as(about).doesNotContain(MARKER);
		JsonNode body = api.json().readTree(answer.body());
		assertEquals("MALFORMED_REQUEST", body.path("code").asString(), about);
		assertThat(body.path("message").asString()).isNotBlank();
		assertThat(body.path("errors").isArray()).isTrue();
		assertEquals("corr-12345678", body.path("correlationId").asString(), about);
	}

	/** No filter runs before the container refuses such a request, so the answer has no correlation id. */
	private void assertContainerRefusal(int status, String code, Answer answer) {
		assertEquals(status, answer.status());
		assertThat(answer.body()).doesNotContain(MARKER);
		assertEquals(code, api.json().readTree(answer.body()).path("code").asString());
	}

	private static void assertNothingLogged(CapturedOutput output) {
		assertThat(output.toString()).doesNotContain(MARKER).doesNotContain("Unexpected error");
	}
}
