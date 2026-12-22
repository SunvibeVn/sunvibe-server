package vn.sunvibe.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.http.HttpRequest;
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
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * A caller cannot fill the log with a long value of one request (SV-098): anybody gets a 401 on any path, without a
 * rate limit, and each writes a line. Real HTTP and the real output, so a line of a library counts too. The
 * {@code Authorization} header is left out: JWTProvider still logs parts of a token's header. The annotations of
 * {@link SecurityErrorBodyApiTest}, so its context is reused.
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

	/** 200 characters of the value, and the time, level, thread, ids and logger in front of it. */
	private static final int LONGEST_LINE = 500;
	private static final String LONG_VALUE = "x".repeat(4096);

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
		assertNoLongLine(output);
	}

	@Test
	void accessDenied_longPath_leavesAShortLine(CapturedOutput output) throws Exception {
		Result result = api.send(api.request(customer, "/features/admin/" + LONG_VALUE)
				.POST(HttpRequest.BodyPublishers.noBody()).build());

		assertEquals(403, result.status(), result.rawBody());
		assertThat(output.toString()).contains("Access denied to /features/admin/xxx");
		assertNoLongLine(output);
	}

	/** On an open path and on a refused one: the query, the usual headers, a body and a parameter that is no number. */
	@Test
	void otherLongValues_leaveNoLongLine(CapturedOutput output) throws Exception {
		for (String path : List.of("/api/v1/public/provinces", "/api/v1/staff/owner-leads")) {
			api.get(null, path + "?q=" + LONG_VALUE);
			for (String header : List.of("User-Agent", "Origin", "Referer", "Cookie", "Accept-Language",
					"Content-Type", "X-Correlation-Id", "X-Forwarded-For", "Range")) {
				api.send(HttpRequest.newBuilder(api.uri(path)).header(header, LONG_VALUE).GET().build());
			}
		}
		api.get(null, "/api/v1/public/listings?page=" + LONG_VALUE);
		api.get(null, "/api/v1/public/listings/" + LONG_VALUE);
		api.get(null, "/api/v1/public/provinces/" + LONG_VALUE + "/wards");
		for (String body : List.of(LONG_VALUE, "{\"" + LONG_VALUE + "\":\"" + LONG_VALUE + "\"}")) {
			for (String path : List.of("/api/v1/public/owner-intake-requests", "/api/v1/public/listing-reports")) {
				api.send(HttpRequest.newBuilder(api.uri(path)).header("Content-Type", "application/json")
						.POST(HttpRequest.BodyPublishers.ofString(body)).build());
			}
		}

		assertNoLongLine(output);
	}

	private static void assertNoLongLine(CapturedOutput output) {
		assertThat(output.toString().lines().filter(line -> line.length() > LONGEST_LINE)
				.map(line -> line.length() + ": " + line.substring(0, LONGEST_LINE)).toList()).isEmpty();
	}
}
