package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.survey.SurveyApiTestSupport.assertError;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The limit of the checklist group saves end to end (SV-444), with two saves a minute so that the test does not depend
 * on the speed of the machine: the next one comes back after thirty seconds. Needs Docker.
 */
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
			"spring.flyway.enabled=true",
			"spring.jpa.hibernate.ddl-auto=validate",
			"app.security.rate-limit.enabled=false",
			"app.survey.checklist.saves-per-minute=2" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SurveyChecklistSaveLimitApiPostgresTest {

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

	private SurveyApiTestSupport survey;
	private ChecklistApiTestSupport checklists;
	private TestUser leader;

	@BeforeAll
	void setUp() throws Exception {
		survey = new SurveyApiTestSupport(new AcquisitionApiTestSupport(port, userRepository, passwordEncoder,
				ulidGenerator), jdbc, "0965");
		checklists = new ChecklistApiTestSupport(survey, jdbc, ulidGenerator::generateId);
		leader = survey.user("Limit Leader", "SALE_LEADER");
	}

	@AfterAll
	void tearDown() {
		survey.cleanUp();
	}

	/** A refused save and one that changes nothing count; every group is refused after them, and reads still answer. */
	@Test
	void save_pastTheLimitOfTheUser_is429WithRetryAfterForEveryGroup() throws Exception {
		TestUser sale = survey.user("Limit Sale", "SALE");
		TestUser saleB = survey.user("Limit Sale B", "SALE");
		String id = checklists.started(sale, checklists.visited(leader, sale).appointmentId());
		JsonNode checklist = checklists.readOk(sale, id).body();
		ObjectNode content = ChecklistApiTestSupport.input(checklist, "parts");
		ObjectNode tooLong = content.deepCopy();
		tooLong.set("accessRoute", checklists.value("x".repeat(5_000)));

		assertError(checklists.put(sale, id, "parts", 0, tooLong, null, null), 400, "VALIDATION_FAILED",
				"content.accessRoute.value");
		assertEquals(200, checklists.put(sale, id, "parts", 0, content, null, null).status());
		for (String group : ChecklistApiTestSupport.GROUPS) {
			Result refused = checklists.put(sale, id, group, 0,
					ChecklistApiTestSupport.input(checklist, group), null, null);

			assertError(refused, 429, "RATE_LIMITED", null);
			assertEquals(0, refused.body().path("errors").size(), group);
			int retryAfter = Integer.parseInt(refused.header("Retry-After"));
			assertTrue(retryAfter >= 1 && retryAfter <= 30, group + ": " + retryAfter);
		}

		checklists.readOk(sale, id);
		assertError(checklists.put(saleB, id, "parts", 0, content, null, null), 404, "NOT_FOUND", null);
	}
}
