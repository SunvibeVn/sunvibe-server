package vn.sunvibe.config.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.RawHttp;
import vn.sunvibe.RawHttp.Answer;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * A header value is cleaned before it is read, and a refused credential stays refused. Real HTTP through the whole
 * filter chain. The annotations of {@code SecurityErrorBodyApiTest}, so its context is reused.
 */
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
			"spring.flyway.enabled=true",
			"spring.jpa.hibernate.ddl-auto=validate",
			"app.security.rate-limit.enabled=false" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class RequestHeaderCleaningApiTest {

	private static final String OPEN = "/api/v1/public/provinces";
	private static final String STAFF_ONLY = "/api/v1/staff/owner-leads";
	private static final String ORIGIN = "http://localhost:3000";
	/** A control character outside ASCII: a header may carry it, and no text needs it. */
	private static final String CONTROL = "\u0085";
	private static final String VIETNAMESE_USER_AGENT = "User-Agent: "
			+ RawHttp.utf8Bytes("Sunvibe (M\u00e1y c\u1ee7a Th\u1edd)");
	private static final String LONG_VALUE = "x".repeat(4096);

	@Value("${local.server.port}")
	private int port;

	@Autowired
	private UserDomainRepository userRepository;

	@Autowired
	private BCryptPasswordEncoder passwordEncoder;

	@Autowired
	private IdGenerator<String> ulidGenerator;

	private TestUser sale;

	@BeforeAll
	void users() throws Exception {
		AcquisitionApiTestSupport api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder, ulidGenerator);
		sale = api.logIn(api.createUser(UserStatus.ACTIVE, "SALE"));
	}

	@Test
	void unreadableToken_isRefusedAndLogsTheExceptionClassOnly(CapturedOutput output) throws Exception {
		String authorization = "Authorization: Bearer " + CONTROL + LONG_VALUE;

		assertEquals(200, get(OPEN, authorization).status());
		assertEquals(401, get(STAFF_ONLY, authorization).status());

		assertThat(output.toString().lines().filter(line -> line.contains("Rejected invalid access token: ")))
				.hasSize(2).allMatch(line -> line.endsWith("Exception"));
		assertThat(output.toString()).doesNotContain("Cannot set user authentication").doesNotContain("x".repeat(50));
	}

	/** A character put into a working token never leaves a working token, wherever it stands. */
	@Test
	void validTokenWithAControlCharacter_staysRefused() throws Exception {
		String token = sale.secret();
		assertEquals(200, get(STAFF_ONLY, "Authorization: Bearer " + token).status(), "the token itself works");

		for (String value : List.of("Bearer " + token + CONTROL, "Bearer " + CONTROL + token, "Bearer" + CONTROL + token,
				CONTROL + "Bearer " + token, "Bearer " + token.replaceFirst("\\.", CONTROL),
				"Bearer " + token.substring(0, token.length() - 1) + CONTROL)) {
			assertEquals(401, get(STAFF_ONLY, "Authorization: " + value).status());
		}
	}

	/** One value that is cleaned changes no other header of the request. */
	@Test
	void vietnameseUserAgent_otherHeadersKeepTheirValue() throws Exception {
		Answer answer = get(STAFF_ONLY, VIETNAMESE_USER_AGENT, "Authorization: Bearer " + sale.secret(),
				"Origin: " + ORIGIN, "X-Correlation-Id: corr-12345678", "Accept: application/json");

		assertEquals(200, answer.status(), answer.body());
		assertEquals(ORIGIN, answer.header("Access-Control-Allow-Origin"));
		assertEquals("true", answer.header("Access-Control-Allow-Credentials"));
		assertEquals("corr-12345678", answer.header("X-Correlation-Id"));
	}

	@Test
	void vietnameseUserAgent_preflightIsAnswered() throws Exception {
		Answer answer = RawHttp.send(port, "OPTIONS", STAFF_ONLY, List.of(VIETNAMESE_USER_AGENT, "Origin: " + ORIGIN,
				"Access-Control-Request-Method: GET", "Access-Control-Request-Headers: authorization"), null);

		assertEquals(200, answer.status());
		assertEquals(ORIGIN, answer.header("Access-Control-Allow-Origin"));
	}

	@Test
	void originWithAControlCharacter_isNotAnAllowedOrigin() throws Exception {
		for (String origin : List.of(ORIGIN + CONTROL, CONTROL + ORIGIN, ORIGIN.replace("host", "hos" + CONTROL))) {
			Answer answer = get(OPEN, "Origin: " + origin);

			assertEquals(403, answer.status());
			assertNull(answer.header("Access-Control-Allow-Origin"));
		}
	}

	/**
	 * The answer repeats what the two headers of a preflight hold; the server can write it, and no line of the log holds it.
	 * The parameter of an accepted form is not repeated ({@link AcceptHeaderFilter}).
	 */
	@Test
	void valueTheAnswerRepeats_isWrittenAndNotLogged(CapturedOutput output) throws Exception {
		String value = "a" + CONTROL + LONG_VALUE;
		Answer headers = RawHttp.send(port, "OPTIONS", OPEN, List.of("Origin: " + ORIGIN,
				"Access-Control-Request-Method: GET", "Access-Control-Request-Headers: " + value), null);
		Answer method = RawHttp.send(port, "OPTIONS", OPEN, List.of("Origin: " + ORIGIN,
				"Access-Control-Request-Method: " + value), null);
		Answer accept = get(OPEN, "Accept: application/json;v=\"" + value + "\"");

		assertThat(output.toString()).doesNotContain("x".repeat(50)).doesNotContain("has been removed");
		String repeated = "a?" + LONG_VALUE;
		assertEquals(200, headers.status());
		assertEquals(repeated, headers.header("Access-Control-Allow-Headers"));
		assertEquals(200, method.status());
		assertThat(method.header("Access-Control-Allow-Methods")).isEqualTo(repeated);
		assertEquals(200, accept.status());
		assertEquals("application/json", accept.header("Content-Type"));
	}

	private Answer get(String path, String... headerLines) throws Exception {
		return RawHttp.send(port, "GET", path, List.of(headerLines), null);
	}
}
