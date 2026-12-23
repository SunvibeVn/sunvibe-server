package vn.sunvibe.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import vn.sunvibe.RawHttp;
import vn.sunvibe.RawHttp.Answer;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.MediaApiTestBase;

/**
 * An error keeps its answer whatever the Accept header says: the status, the JSON body and the log lines of the same
 * request without that header, in every module. An operation that has only JSON to give answers 406 to a request that
 * takes none. Real HTTP and the real output, so a line of a library counts too. The context of the survey media tests,
 * where the inventory intake is on.
 */
@ExtendWith(OutputCaptureExtension.class)
class ErrorAnswerAcceptApiTest extends MediaApiTestBase {

	private static final String ORIGIN = "http://localhost:3000";
	private static final String MARKER = "zqmarker";
	private static final String MISSING = "01JNOSUCHROW00000000000000";
	/** Values a body is refused for, which no log line holds. */
	private static final String TYPED = "{\"email\":\"" + MARKER + "\",\"phone\":\"" + MARKER + "\"}";
	private static final String FAULT = "/api/v1/zq-fault";

	/** As many entries as Spring reads. */
	private static final String LONGEST_LIST = IntStream.range(0, 50).mapToObj(i -> "application/json;a=" + i)
			.collect(Collectors.joining(","));

	private static final String LIST_WITH_TEXT = IntStream.range(0, 49).mapToObj(i -> "application/json;n=\"" + MARKER + i + "\"")
			.collect(Collectors.joining(",")) + ",*/*";

	/** What a browser, a client library and our web app send, and no header at all. */
	private static final List<String> WITH_JSON = List.of("", "application/json", "*/*", "application/json, text/plain, */*",
			"text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8", LONGEST_LIST, LIST_WITH_TEXT,
			"application/json;charset='utf-8'", "application/json;n=\"\\\\\";charset=\"" + MARKER + " text\"");

	/** JSON in a character set the answer is not written in. */
	private static final String OTHER_CHARSET = "application/json;charset=ISO-8859-1";

	private static final List<String> WITHOUT_JSON = List.of("text/html", "image/png, text/*;q=0.5", MARKER + "/" + MARKER,
			OTHER_CHARSET);

	/** A list with more matches than Spring compares. */
	private static final String TOO_LONG = IntStream.range(0, 26).mapToObj(i -> "*/*;q=0." + (100 + i))
			.collect(Collectors.joining(","));

	private static final List<String> UNREADABLE = List.of(MARKER, "text/html;" + MARKER,
			"application/json;Q=\"" + MARKER + " text\"", "application/json;Q=" + MARKER + ",*/*");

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

	@Autowired
	private RequestMappingHandlerMapping requestMappingHandlerMapping;

	private final AtomicInteger requests = new AtomicInteger();
	private TestUser admin;
	private TestUser customer;

	@BeforeAll
	void users() throws Exception {
		AcquisitionApiTestSupport api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder, ulidGenerator);
		admin = api.logIn(api.createUser(UserStatus.ACTIVE, "ADMIN"));
		customer = api.logIn(api.createUser(UserStatus.ACTIVE, "CUSTOMER"));
	}

	@AfterAll
	void deleteUsers() {
		AcquisitionApiTestSupport.deleteUsers(jdbc, List.of(admin.userId(), customer.userId()));
	}

	private enum Caller { NOBODY, ADMIN, CUSTOMER }

	private record Call(String name, Caller caller, String method, String path, int status, String text) {

		@Override
		public String toString() {
			return name;
		}
	}

	/** One read per exception handler: modules that catch every exception themselves, and those that do not. */
	static Stream<Call> reads() {
		return Stream.of(
				new Call("acquisition", Caller.ADMIN, "GET", "/api/v1/staff/owner-leads", 200, "items"),
				new Call("survey", Caller.ADMIN, "GET", "/api/v1/staff/survey-appointments", 200, "items"),
				new Call("brokerage", Caller.ADMIN, "GET", "/api/v1/staff/brokerage-agreements", 200, "items"),
				new Call("listing", Caller.ADMIN, "GET", "/api/v1/staff/listings", 200, "items"),
				new Call("listing, public", Caller.NOBODY, "GET", "/api/v1/public/listings", 200, "cards"),
				new Call("administrative areas", Caller.NOBODY, "GET", "/api/v1/public/provinces", 200, "code"),
				new Call("auth", Caller.ADMIN, "GET", "/api/v1/me", 200, "fullName"),
				new Call("property, the global handler", Caller.ADMIN, "GET", "/api/v1/staff/inventory-cases", 200, "items"),
				new Call("no module", Caller.NOBODY, "GET", "/actuator/health", 200, "UP"));
	}

	/** The refusals of a module, of the global handler, of the framework and of the filters. */
	static Stream<Call> refusals() {
		return Stream.of(
				new Call("acquisition 404", Caller.ADMIN, "GET", "/api/v1/staff/owner-leads/" + MISSING, 404, "NOT_FOUND"),
				new Call("property 404", Caller.ADMIN, "GET", "/api/v1/staff/inventory-cases/" + MISSING, 404, "NOT_FOUND"),
				new Call("administrative areas 404", Caller.NOBODY, "GET", "/api/v1/public/provinces/99/wards", 404,
						"NOT_FOUND"),
				new Call("brokerage 404", Caller.ADMIN, "GET", "/api/v1/staff/brokerage-agreements/" + MISSING, 404,
						"NOT_FOUND"),
				new Call("listing 404", Caller.ADMIN, "GET", "/api/v1/staff/listings/" + MISSING, 404, "NOT_FOUND"),
				new Call("survey photo 404", Caller.ADMIN, "GET", "/api/v1/staff/survey-media/" + MISSING
						+ "/content/full", 404, "NOT_FOUND"),
				new Call("listing filter 404", Caller.NOBODY, "GET", "/api/v1/public/listings/zz", 404, "NOT_FOUND"),
				new Call("unknown path", Caller.ADMIN, "GET", "/api/v1/no-such", 404, "RESOURCE_NOT_FOUND"),
				new Call("parameter 400", Caller.ADMIN, "GET", "/api/v1/staff/inventory-cases?page=x", 400,
						"VALIDATION_FAILED"),
				new Call("acquisition 400", Caller.NOBODY, "POST", "/api/v1/public/owner-intake-requests", 400,
						"VALIDATION_FAILED"),
				new Call("auth 400", Caller.NOBODY, "POST", "/api/v1/auth/login", 400, "VALIDATION_FAILED"),
				new Call("wrong method", Caller.ADMIN, "POST", "/api/v1/staff/inventory-cases", 405, "METHOD_NOT_ALLOWED"),
				new Call("role of an operation", Caller.CUSTOMER, "GET", "/api/v1/staff/inventory-cases", 403, "FORBIDDEN"),
				new Call("role of a path", Caller.CUSTOMER, "GET", "/api/v1/staff/owner-leads", 403, "FORBIDDEN"),
				new Call("no token", Caller.NOBODY, "GET", "/api/v1/staff/owner-leads", 401, "UNAUTHORIZED"));
	}

	// ==================== what does not change ====================

	@ParameterizedTest(name = "{0}")
	@MethodSource({ "reads", "refusals" })
	void jsonAccepted_sameAnswer(Call call, CapturedOutput output) throws Exception {
		Exchange plain = send(call, "", output);

		assertEquals(call.status(), plain.status());
		assertThat(plain.body()).contains(call.text());
		for (String accept : WITH_JSON) {
			Exchange exchange = send(call, accept, output);

			assertEquals(plain.status(), exchange.status(), accept);
			assertEquals(plain.body(), exchange.body(), accept);
			assertThat(exchange.contentType()).as(accept).contains("json");
			assertThat(exchange.lines()).as(accept).hasSameSizeAs(plain.lines());
			assertNoTraceAndNoTextOfTheRequest(exchange, accept);
		}
	}

	/** There is nothing in it to accept. */
	@Test
	void answerWithoutABody_doesNotAskWhatIsAccepted() throws Exception {
		for (String accept : List.of("text/html", MARKER)) {
			assertEquals(204, RawHttp.send(port, "POST", "/api/v1/auth/session/logout",
					List.of("Origin: " + ORIGIN, "Accept: " + accept), null).status(), accept);
		}
	}

	// ==================== no JSON accepted ====================

	@ParameterizedTest(name = "{0}")
	@MethodSource("reads")
	void read_noJsonAccepted_answers406InOneLine(Call call, CapturedOutput output) throws Exception {
		Exchange plain = send(call, "", output);
		for (String accept : Stream.of(WITHOUT_JSON, UNREADABLE, List.of(TOO_LONG)).flatMap(List::stream).toList()) {
			Exchange exchange = send(call, accept, output);

			assertEquals(406, exchange.status(), accept);
			assertEquals("application/json", exchange.contentType(), accept);
			assertThat(exchange.body()).as(accept).isEqualTo(
					"{\"code\":\"MALFORMED_REQUEST\",\"message\":\"The request was refused.\",\"errors\":[],\"correlationId\":\"\"}");
			assertThat(exchange.lines()).as(accept).hasSize(plain.lines().size() + 1)
					.filteredOn(line -> line.contains("Request refused by the framework") && line.contains("(406)")).hasSize(1);
			assertNoTraceAndNoTextOfTheRequest(exchange, accept);
		}
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("refusals")
	void refusal_noJsonAccepted_keepsItsAnswer(Call call, CapturedOutput output) throws Exception {
		Exchange plain = send(call, "", output);
		for (String accept : Stream.of(WITHOUT_JSON, UNREADABLE, List.of(OTHER_CHARSET + ", */*", TOO_LONG))
				.flatMap(List::stream).toList()) {
			Exchange exchange = send(call, accept, output);

			assertEquals(call.status(), exchange.status(), accept);
			assertEquals(plain.body(), exchange.body(), accept);
			assertEquals(plain.contentType(), exchange.contentType(), accept);
			assertThat(exchange.lines()).as(accept).hasSameSizeAs(plain.lines());
			assertNoTraceAndNoTextOfTheRequest(exchange, accept);
		}
	}

	/** A fault of the server is answered 500 and leaves its stack trace once, as without the header. */
	@Test
	void unexpectedFault_noJsonAccepted_leavesItsStackTraceOnce(CapturedOutput output) throws Exception {
		RequestMappingInfo mapping = RequestMappingInfo.paths(FAULT)
				.options(requestMappingHandlerMapping.getBuilderConfiguration()).build();
		requestMappingHandlerMapping.registerMapping(mapping, new FaultyOperation(),
				FaultyOperation.class.getDeclaredMethod("read"));
		try {
			Call call = new Call("fault", Caller.ADMIN, "GET", FAULT, 500, "INTERNAL_ERROR");
			Exchange plain = send(call, "", output);
			assertThat(plain.body()).contains(call.text());
			for (String accept : List.of("", "text/html", OTHER_CHARSET, MARKER)) {
				Exchange exchange = send(call, accept, output);

				assertEquals(500, exchange.status(), accept);
				assertEquals(plain.body(), exchange.body(), accept);
				assertThat(exchange.log().split("at " + FaultyOperation.class.getName().replace("$", "\\$"), -1))
						.as("stack traces for " + accept).hasSize(2);
				assertThat(exchange.log()).as(accept).doesNotContain(MARKER);
			}
		} finally {
			requestMappingHandlerMapping.unregisterMapping(mapping);
		}
	}

	static class FaultyOperation {

		@ResponseBody
		public List<String> read() {
			throw new IllegalStateException("a fault of the server");
		}
	}

	// ==================== helpers ====================

	/** @param lines the log lines of this request, by its correlation id; @param log all that was logged meanwhile */
	private record Exchange(int status, String contentType, String body, List<String> lines, String log) {
	}

	private Exchange send(Call call, String accept, CapturedOutput output) throws Exception {
		String correlationId = "corr-accept-%06d".formatted(requests.incrementAndGet());
		List<String> headers = new ArrayList<>(List.of("Origin: " + ORIGIN, "X-Correlation-Id: " + correlationId));
		if (!accept.isEmpty()) {
			headers.add("Accept: " + accept);
		}
		if (call.caller() != Caller.NOBODY) {
			headers.add("Authorization: Bearer " + (call.caller() == Caller.ADMIN ? admin : customer).secret());
		}
		if (call.method().equals("POST")) {
			headers.add("Content-Type: application/json");
		}
		int before = output.toString().length();
		Answer answer = RawHttp.send(port, call.method(), call.path(), headers, call.method().equals("POST") ? TYPED : null);
		String log = output.toString().substring(before);
		assertEquals(ORIGIN, answer.header("Access-Control-Allow-Origin"), accept);
		return new Exchange(answer.status(), answer.header("Content-Type"),
				answer.body().replace(correlationId, "").replaceAll("\"errorTime\":\"[^\"]*\"", ""),
				log.lines().filter(line -> line.contains(correlationId)).toList(), log);
	}

	private static void assertNoTraceAndNoTextOfTheRequest(Exchange exchange, String accept) {
		assertThat(exchange.log()).as(accept).doesNotContain("\tat ").doesNotContain("Failure in @ExceptionHandler")
				.doesNotContain(MARKER);
	}
}
