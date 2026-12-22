package vn.sunvibe.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpRequest;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.endpoint.web.WebEndpointsSupplier;
import org.springframework.boot.health.contributor.HealthContributor;
import org.springframework.boot.health.contributor.HealthContributors;
import org.springframework.boot.health.registry.HealthContributorRegistry;
import org.springframework.boot.jdbc.health.DataSourceHealthIndicator;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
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
	private static final String DOWN = "{\"status\":\"DOWN\"}";

	@Value("${local.server.port}")
	private int port;

	@Autowired
	private UserDomainRepository userRepository;

	@Autowired
	private BCryptPasswordEncoder passwordEncoder;

	@Autowired
	private IdGenerator<String> ulidGenerator;

	@Autowired
	private WebEndpointsSupplier webEndpoints;

	@Autowired
	private HealthContributorRegistry contributors;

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

		assertAnswer(200, UP, health);
	}

	@Test
	void health_signedInAdmin_getsNoDetailEither() throws Exception {
		Result health = api.get(admin, HEALTH);

		assertAnswer(200, UP, health);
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

	/** The 401 of the chain would hide an endpoint that is exposed by mistake, so this asks what is exposed. */
	@Test
	void exposedEndpoints_areHealthAlone() {
		assertEquals(List.of("health"),
				webEndpoints.getEndpoints().stream().map(endpoint -> endpoint.getEndpointId().toString()).toList());
	}

	/** Not mail, the photo store or ClamAV: without them the API still serves everything else. */
	@Test
	void health_dependsOnTheDatabaseAlone() {
		assertEquals(List.of("db"), contributors.stream().map(HealthContributors.Entry::name).toList());
	}

	@Test
	void health_databaseGone_answersDownAndNothingElse() throws Exception {
		HealthContributor database = contributors.getContributor("db");
		assertInstanceOf(DataSourceHealthIndicator.class, database);
		contributors.unregisterContributor("db");
		try {
			contributors.registerContributor("db", new DataSourceHealthIndicator(
					new DriverManagerDataSource("jdbc:postgresql://localhost:1/nobody-answers", "nobody", "")));

			for (TestUser caller : new TestUser[] { null, admin }) {
				Result health = api.get(caller, HEALTH);

				assertAnswer(503, DOWN, health);
			}
		} finally {
			contributors.unregisterContributor("db");
			contributors.registerContributor("db", database);
		}
		assertAnswer(200, UP, api.get(null, HEALTH));
	}

	@Test
	void health_otherMethod_isRefused() throws Exception {
		Result result = api.send(HttpRequest.newBuilder(api.uri(HEALTH))
				.POST(HttpRequest.BodyPublishers.noBody()).build());

		assertEquals(401, result.status(), result.rawBody());
	}

	private static void assertAnswer(int status, String body, Result answer) {
		assertEquals(status, answer.status(), answer.rawBody());
		assertEquals(body, answer.response().body());
	}
}
