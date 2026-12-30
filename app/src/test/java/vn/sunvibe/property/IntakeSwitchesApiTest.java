package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.property.core.domain.model.intake.IntakeSourceRef;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.SelectedSpace;
import vn.sunvibe.property.core.domain.model.property.enums.AssetType;
import vn.sunvibe.property.core.domain.model.property.enums.RentalLayout;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.infrastructure.config.IntakeSwitchesConfig;
import vn.sunvibe.property.core.infrastructure.config.RuntimePaperPathSwitch;
import vn.sunvibe.property.core.presentation.filter.IntakeEnabledFilter;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * The switches of property-create intake A-11, D5-17 on their defaults: the intake is off and so is the legacy direct create
 * (SV-217), so every path of theirs answers as if it did not exist, after the chain: no token 401, any token 404. Both
 * switches on stop the start-up.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate",
		"app.security.rate-limit.enabled=false" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class IntakeSwitchesApiTest {

	private static final String LEAD = "01LEAD000000000000000000AA";

	@Value("${local.server.port}")
	private int port;

	@Autowired
	private UserDomainRepository userRepository;

	@Autowired
	private BCryptPasswordEncoder passwordEncoder;

	@Autowired
	private IdGenerator<String> ids;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private InventoryIntakeDomainRepository intakes;

	@Autowired
	private PlatformTransactionManager transactions;

	private AcquisitionApiTestSupport api;
	private SurveyApiTestSupport survey;
	private TestUser sale;
	private TestUser manager;
	private TestUser customer;

	@BeforeAll
	void setUp() throws Exception {
		api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder, ids);
		survey = new SurveyApiTestSupport(api, jdbc, "0996");
		sale = api.logIn(api.createUser("Switch Sale", UserStatus.ACTIVE, "SALE"));
		manager = api.logIn(api.createUser("Switch Manager", UserStatus.ACTIVE, "SALES_MANAGER"));
		customer = api.logIn(api.createUser("Switch Customer", UserStatus.ACTIVE, "CUSTOMER"));
	}

	@Test
	void switchOff_404WithToken_401Without() throws Exception {
		for (String path : new String[]{"/api/v1/staff/owner-leads/" + LEAD + "/inventory-intake",
				"/api/v1/staff/inventory-cases", "/api/v1/me/property-confirmations"}) {
			Result withToken = api.get(sale, path);
			assertEquals(404, withToken.status(), path);
			assertEquals("NOT_FOUND", withToken.body().path("code").asString(), path);
			assertEquals(404, api.get(customer, path).status(), path);
			Result without = api.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
					.timeout(Duration.ofSeconds(30)).GET().build());
			assertEquals(401, without.status(), path);
		}
	}

	@Test
	void switchOff_writePath_404() throws Exception {
		Result write = api.post(sale, "/api/v1/staff/owner-leads/" + LEAD + "/inventory-intake/completion", Map.of());

		assertEquals(404, write.status());
		assertEquals(404, api.post(manager, "/api/v1/staff/inventory-cases/" + LEAD + "/owner-answers", Map.of()).status());
	}

	/** SV-217: an environment that sets nothing does not open the legacy create. */
	@Test
	void directCreate_onTheDefaults_404WithToken_401Without() throws Exception {
		for (TestUser caller : new TestUser[]{sale, customer}) {
			// the encoded letter reaches the same controller, so it must meet the same closed switch
			for (String path : new String[]{"/api/v1/properties", "/api/v1/propertie%73"}) {
				Result withToken = api.post(caller, path, Map.of());
				assertEquals(404, withToken.status(), withToken.rawBody());
				assertEquals("NOT_FOUND", withToken.body().path("code").asString());
			}
		}
		Result without = api.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/properties"))
				.timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString("{}")).build());
		assertEquals(401, without.status());
	}

	/** The two never run together: that would let a legacy property dodge the intake. */
	@Test
	void bothOn_failsStart() {
		MockEnvironment both = new MockEnvironment().withProperty("app.property.intake.enabled", "true")
				.withProperty("app.property.direct-create.enabled", "true");

		IllegalStateException failure = assertThrows(IllegalStateException.class, () -> new IntakeSwitchesConfig(both));

		assertTrue(failure.getMessage().contains("app.property.direct-create.enabled"), failure.getMessage());
	}

	@Test
	void eitherAlone_starts() {
		new IntakeSwitchesConfig(new MockEnvironment().withProperty("app.property.intake.enabled", "true")
				.withProperty("app.property.direct-create.enabled", "false"));
		new IntakeSwitchesConfig(new MockEnvironment().withProperty("app.property.direct-create.enabled", "true"));
		new IntakeSwitchesConfig(new MockEnvironment());
	}

	/** With no value at all the direct create counts as off for the start-up guard. */
	@Test
	void directCreateUnset_intakeAloneStarts() {
		new IntakeSwitchesConfig(new MockEnvironment().withProperty("app.property.intake.enabled", "true"));
	}

	/** And for the filter. */
	@Test
	void directCreateUnset_filterAnswers404() {
		new ApplicationContextRunner().withBean(JsonMapper.class, () -> JsonMapper.builder().build())
				.withBean(IntakeEnabledFilter.class).run(context -> {
					MockHttpServletResponse response = new MockHttpServletResponse();
					context.getBean(IntakeEnabledFilter.class).doFilter(new MockHttpServletRequest("POST", "/api/v1/properties"),
							response, new MockFilterChain());
					assertEquals(404, response.getStatus());
				});
	}

	// ==================== a landlord withdraws while the intake is off ====================

	/** Evidence of a landlord that waits on the lead, from before the intake was turned off; its survey is gone. */
	private void addEvidence(String lead, Set<String> records) {
		InventoryIntake row = InventoryIntake.create(ids.generateId(), 1, lead, 1, new IntakeSourceRef(ids.generateId(),
						"a".repeat(64), RentalLayout.WHOLE, AssetType.HOUSE, SurveyApiTestSupport.WARD, "1 bach dang", 16.07, 108.22),
				List.of(new SelectedSpace(ids.generateId(), "A1", "Floor 1")), Instant.now());
		new TransactionTemplate(transactions).executeWithoutResult(status -> intakes.insert(row));
		PaperOwnerFixture landlords = new PaperOwnerFixture(jdbc, ids, sale.userId(), manager.userId(), records);
		landlords.waiting(row.getId(), landlords.record("+84990000001"));
	}

	/** The command or read runs on a lead of the Sale that holds such evidence. */
	private void inEvidence(Evidence body) throws Exception {
		Set<String> records = new HashSet<>();
		String lead = survey.lead(manager, sale, "CONTACTED");
		try {
			addEvidence(lead, records);
			body.with(lead);
		} finally {
			for (String table : List.of("inventory_old_confirmation_answers", "inventory_owner_withdrawals",
					"inventory_owner_proofs", "inventory_intakes")) {
				jdbc.update("delete from " + table + " where lead_id = ?", lead);
			}
			SurveyApiTestSupport.deleteSurveyRows(jdbc, List.of(lead));
			AcquisitionApiTestSupport.deleteLeads(jdbc, List.of(lead));
			records.forEach(record -> jdbc.update("delete from landlord_parties where id = ?", record));
		}
	}

	private interface Evidence {
		void with(String leadId) throws Exception;
	}

	private static String withdrawalsPath(String leadId) {
		return "/api/v1/staff/owner-leads/" + leadId + "/inventory-intake/landlord-withdrawals";
	}

	/** No version: the lead has no current intake. */
	private static Map<String, Object> withdrawal() {
		return Map.of("scope", "PROPERTY", "toldOn", "2026-12-20", "channel", "MESSAGE", "informant", "LANDLORD");
	}

	/** An environment that asks for the paper path without the intake starts, and withdrawals are read there. */
	@Test
	void intakeOff_paperOn_starts_withdrawalWorks() throws Exception {
		new ApplicationContextRunner().withPropertyValues("app.property.intake.enabled=false",
						"app.property.intake.paper-path.enabled=true", "spring.profiles.active=test")
				.withUserConfiguration(IntakeSwitchesConfig.class, RuntimePaperPathSwitch.class).run(context -> {
					assertNull(context.getStartupFailure());
					assertFalse(context.getBean(RuntimePaperPathSwitch.class).on());
				});

		inEvidence(lead -> {
			assertEquals(404, api.get(sale, "/api/v1/staff/owner-leads/" + lead + "/inventory-intake").status());
			Result read = api.get(sale, withdrawalsPath(lead));
			assertEquals(200, read.status(), read.rawBody());
			assertEquals("[\"PROPERTY\"]", read.body().path("scopes").toString());
			assertTrue(read.body().path("version").isNull(), read.rawBody());
		});
	}

	@Test
	void property_intakeOff_works() throws Exception {
		inEvidence(lead -> {
			Result answer = api.post(sale, withdrawalsPath(lead), withdrawal());

			assertEquals(200, answer.status(), answer.rawBody());
			assertEquals(List.of(sale.userId()), jdbc.queryForList("select recorded_by_user_id from inventory_owner_withdrawals"
					+ " where lead_id = ?", String.class, lead));
			assertEquals(1, jdbc.queryForObject("select count(*) from inventory_owner_proofs where lead_id = ? and withdrawn_at is not"
					+ " null", Integer.class, lead));
			assertEquals(1, api.get(manager, withdrawalsPath(lead)).body().path("withdrawals").path("total").asInt());
		});
	}

	/** What a manager does about a landlord waits until the intake is on again; a withdrawal does not. */
	@Test
	void intakeOff_contactAndCorrection_404() throws Exception {
		inEvidence(lead -> {
			for (Map.Entry<String, String> path : LandlordApiTestBase.MANAGER_PATHS.entrySet()) {
				String url = "/api/v1/staff/owner-leads/" + lead + "/inventory-intake/" + path.getKey();
				Result answer = "PUT".equals(path.getValue()) ? api.put(manager, url, Map.of()) : api.post(manager, url, Map.of());
				assertEquals(404, answer.status(), path.getKey());
				assertEquals("NOT_FOUND", answer.body().path("code").asString(), path.getKey());
			}
		});
	}

	/** The landlord's answer about old confirmations comes with the check of the evidence, and waits with it. */
	@Test
	void answer_intakeOff_404() throws Exception {
		inEvidence(lead -> {
			String proof = jdbc.queryForObject("select id from inventory_owner_proofs where lead_id = ? and party_id is not null",
					String.class, lead);

			Result answer = api.post(manager, "/api/v1/staff/owner-leads/" + lead + "/inventory-intake/paper-check/old-confirmations",
					LandlordApiTestBase.oldConfirmations(proof, "IN_DOUBT"));

			assertEquals(404, answer.status(), answer.rawBody());
			assertEquals("NOT_FOUND", answer.body().path("code").asString());
			assertEquals(0, jdbc.queryForObject("select count(*) from inventory_old_confirmation_answers where lead_id = ?",
					Integer.class, lead));
		});
	}

	@Test
	void intakeOff_withdrawalByRole() throws Exception {
		TestUser otherSale = api.logIn(api.createUser("Switch Other Sale", UserStatus.ACTIVE, "SALE"));
		inEvidence(lead -> {
			for (Map.Entry<TestUser, Integer> caller : Map.of(customer, 403, otherSale, 404, sale, 200, manager, 200).entrySet()) {
				assertEquals(caller.getValue(), api.get(caller.getKey(), withdrawalsPath(lead)).status());
				assertEquals(caller.getValue(), api.post(caller.getKey(), withdrawalsPath(lead), withdrawal()).status());
			}
			assertEquals(401, api.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + withdrawalsPath(lead)))
					.timeout(Duration.ofSeconds(30)).GET().build()).status());
		});
	}

	/** One path and two methods are open; an encoded slash is refused before any path is matched. */
	@Test
	void intakeOff_pathsBeside_404() throws Exception {
		inEvidence(lead -> {
			for (String path : List.of(withdrawalsPath(lead) + "/", withdrawalsPath(lead) + "/x",
					"/api/v1/staff/owner-leads/" + lead + "/inventory-intake/landlord")) {
				assertEquals(404, api.get(sale, path).status(), path);
				assertEquals(404, api.post(sale, path, withdrawal()).status(), path);
			}
			assertEquals(404, api.put(sale, withdrawalsPath(lead), withdrawal()).status());
			assertEquals(404, api.delete(sale, withdrawalsPath(lead)).status());
			assertEquals(400, api.post(sale, withdrawalsPath(lead) + "%2Fx", withdrawal()).status());
			assertEquals(0, jdbc.queryForObject("select count(*) from inventory_owner_withdrawals where lead_id = ?", Integer.class, lead));
		});
	}
}
