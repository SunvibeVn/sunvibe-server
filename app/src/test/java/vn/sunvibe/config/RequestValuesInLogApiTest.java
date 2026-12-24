package vn.sunvibe.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpRequest;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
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
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * A log line holds at most 200 characters of a value the caller chose (SV-103): anybody gets a 401 on any path, without
 * a rate limit, and each writes a line. Real HTTP and the real output, so a line of a library counts too. The
 * annotations of {@link SecurityErrorBodyApiTest}, so its context is reused.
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
class RequestValuesInLogApiTest {

	private static final String LONG_VALUE = "x".repeat(4096);
	private static final String LOGGED_AT_MOST = "x".repeat(200);

	@Value("${local.server.port}")
	private int port;

	@Autowired
	private UserDomainRepository userRepository;

	@Autowired
	private BCryptPasswordEncoder passwordEncoder;

	@Autowired
	private IdGenerator<String> ulidGenerator;

	private AcquisitionApiTestSupport api;
	private TestUser customer;

	@BeforeAll
	void users() throws Exception {
		api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder, ulidGenerator);
		customer = api.logIn(api.createUser(UserStatus.ACTIVE, "CUSTOMER"));
	}

	@Test
	void unauthorized_longPath_leavesAShortLine(CapturedOutput output) throws Exception {
		Result result = api.get(null, "/api/v1/" + LONG_VALUE);

		assertEquals(401, result.status(), result.rawBody());
		assertThat(output.toString()).contains("Unauthorized request to /api/v1/xxx");
		assertNoLongValue(output);
	}

	@Test
	void accessDenied_longPath_leavesAShortLine(CapturedOutput output) throws Exception {
		Result result = api.send(api.request(customer, "/features/admin/" + LONG_VALUE)
				.POST(HttpRequest.BodyPublishers.noBody()).build());

		assertEquals(403, result.status(), result.rawBody());
		assertThat(output.toString()).contains("Access denied to /features/admin/xxx");
		assertNoLongValue(output);
	}

	/** Spring's resource handler warns of such a path itself, with the whole path (the logger level in application.yml). */
	@Test
	void staticResource_longRefusedPath_isNotLogged(CapturedOutput output) throws Exception {
		Result result = api.get(null, "/swagger-ui/META-INF/" + LONG_VALUE);

		assertEquals(404, result.status(), result.rawBody());
		assertNoLongValue(output);
	}

	/** On an open path and on a refused one: the query and the usual headers. The statuses show that both were reached. */
	@Test
	void longQueryOrHeader_isNotLogged(CapturedOutput output) throws Exception {
		for (String path : List.of("/api/v1/public/provinces", "/api/v1/staff/owner-leads")) {
			int status = path.contains("/public/") ? 200 : 401;
			assertEquals(status, api.get(null, path + "?q=" + LONG_VALUE).status());
			for (String header : List.of("User-Agent", "Referer", "Cookie", "Accept-Language", "Content-Type",
					"X-Correlation-Id", "X-Forwarded-For", "Range")) {
				Result result = api.send(HttpRequest.newBuilder(api.uri(path)).header(header, LONG_VALUE).GET().build());

				assertEquals(status, result.status(), path + " with " + header);
			}
			Result foreign = api.send(HttpRequest.newBuilder(api.uri(path)).header("Origin", LONG_VALUE).GET().build());

			assertEquals(403, foreign.status(), path);
		}

		assertNoLongValue(output);
	}

	/** A parameter that is no number, a path variable, a body that is no JSON and an unknown field. */
	@Test
	void longParameterOrBody_isNotLogged(CapturedOutput output) throws Exception {
		assertClientError(api.get(null, "/api/v1/public/listings?page=" + LONG_VALUE));
		assertClientError(api.get(null, "/api/v1/public/listings/" + LONG_VALUE));
		assertClientError(api.get(null, "/api/v1/public/provinces/" + LONG_VALUE + "/wards"));
		for (String body : List.of(LONG_VALUE, "{\"" + LONG_VALUE + "\":\"" + LONG_VALUE + "\"}")) {
			assertClientError(postJson("/api/v1/public/owner-intake-requests", body));
			// Reads no request and answers each the same (listing-detail E07-S3 spec E07S3-D1)
			assertEquals(202, postJson("/api/v1/public/listing-reports", body).status());
		}

		assertNoLongValue(output);
	}

	/**
	 * A header line and a cookie the container cannot read: no log line quotes them. It writes such a line once a day at
	 * INFO, so the levels are asserted too: another test of the same run may have had that one line.
	 */
	@Test
	void headerTheContainerCannotRead_isNotLogged(CapturedOutput output) throws Exception {
		for (String logger : List.of("org.apache.coyote.http11.Http11Processor",
				"org.apache.tomcat.util.http.parser.Cookie")) {
			assertFalse(LoggerFactory.getLogger(logger).isInfoEnabled(), logger);
			assertTrue(LoggerFactory.getLogger(logger).isWarnEnabled(), logger);
		}
		String path = "/api/v1/public/provinces";

		assertEquals(400, RawHttp.send(port, "GET", path, List.of("X-Name: a\u0001" + LONG_VALUE), null).status());
		assertEquals(200, RawHttp.send(port, "GET", path, List.of("Cookie: a=\"b c" + LONG_VALUE), null).status());
		assertNoLongValue(output);
	}

	private Result postJson(String path, String body) throws Exception {
		return api.send(HttpRequest.newBuilder(api.uri(path)).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(body)).build());
	}

	private static void assertClientError(Result result) {
		assertThat(result.status()).as(result.rawBody()).isBetween(400, 499);
	}

	/** The value and not the length of a line: a long line of a job in the background is none of this test's business. */
	private static void assertNoLongValue(CapturedOutput output) {
		assertThat(output.toString().lines().filter(line -> line.contains(LOGGED_AT_MOST + "x"))
				.map(line -> line.length() + ": " + line.substring(0, Math.min(300, line.length()))).toList()).isEmpty();
	}
}
