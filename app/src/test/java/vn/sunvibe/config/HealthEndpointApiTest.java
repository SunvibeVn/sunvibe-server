package vn.sunvibe.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpRequest;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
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
 * The one health answer of the API (SV-098): {@code GET /actuator/health} says UP or DOWN and nothing else, to
 * everybody, and no other actuator path answers. The annotations of {@link SecurityErrorBodyApiTest}, so its context is
 * reused.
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
class HealthEndpointApiTest {

	private static final String HEALTH = "/actuator/health";
	private static final String UP = "{\"status\":\"UP\"}";

	@Value("${local.server.port}")
	private int port;

	@Autowired
	private UserDomainRepository userRepository;

	@Autowired
	private BCryptPasswordEncoder passwordEncoder;

	@Autowired
	private IdGenerator<String> ulidGenerator;

	private AcquisitionApiTestSupport api;
	private TestUser admin;

	@BeforeAll
	void users() throws Exception {
		api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder, ulidGenerator);
		admin = api.logIn(api.createUser(UserStatus.ACTIVE, "ADMIN"));
	}

	@Test
	void health_withoutToken_answersUpAndNothingElse() throws Exception {
		Result health = api.get(null, HEALTH);

		assertEquals(200, health.status(), health.rawBody());
		assertEquals(UP, health.rawBody());
	}

	@Test
	void health_signedInAdmin_getsNoDetailEither() throws Exception {
		Result health = api.get(admin, HEALTH);

		assertEquals(200, health.status(), health.rawBody());
		assertEquals(UP, health.rawBody());
	}

	@Test
	void everyOtherActuatorPath_isRefused() throws Exception {
		for (String path : List.of("/actuator", "/actuator/health/db", "/actuator/health/liveness",
				"/actuator/health/readiness", "/actuator/info", "/actuator/metrics", "/actuator/env", "/actuator/beans",
				"/actuator/configprops", "/actuator/conditions", "/actuator/loggers", "/actuator/mappings",
				"/actuator/threaddump", "/actuator/heapdump", "/actuator/prometheus", "/actuator/scheduledtasks",
				"/actuator/flyway", "/actuator/shutdown")) {
			for (TestUser caller : new TestUser[] { null, admin }) {
				Result result = api.get(caller, path);

				assertTrue(result.status() == 401 || result.status() == 404, path + " answered " + result.status());
			}
		}
	}

	@Test
	void health_otherMethod_isRefused() throws Exception {
		Result result = api.send(HttpRequest.newBuilder(api.uri(HEALTH))
				.POST(HttpRequest.BodyPublishers.noBody()).build());

		assertEquals(401, result.status(), result.rawBody());
	}
}
