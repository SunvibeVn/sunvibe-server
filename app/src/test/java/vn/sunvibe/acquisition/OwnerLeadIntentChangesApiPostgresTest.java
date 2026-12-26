package vn.sunvibe.acquisition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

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
import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * The requirement changes of a lead as staff read them (survey-schedule US-5, BR-8): the newest 20 with their number in
 * the detail. The changes are rows written by JDBC, one a minute. Needs Docker.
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
class OwnerLeadIntentChangesApiPostgresTest {

	private static final String LEADS = SurveyApiTestSupport.LEADS;
	private static final Instant T0 = Instant.parse("2026-12-01T02:00:00Z");

	/** Ids of the rows written by JDBC, far below any generated id. */
	private static final AtomicLong ROW_IDS = new AtomicLong(3_000_000);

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
	private AcquisitionApiTestSupport api;
	private TestUser sale;
	private TestUser leader;

	@BeforeAll
	void setUp() throws Exception {
		api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder, ulidGenerator);
		survey = new SurveyApiTestSupport(api, jdbc, "0373");
		sale = survey.user("Changes Sale", "SALE");
		leader = survey.user("Changes Leader", "SALE_LEADER");
	}

	@AfterAll
	void tearDown() {
		survey.cleanUp();
	}

	// ==================== the detail ====================

	@Test
	void detail_upToTwentyChanges_listsEachOldestFirst() throws Exception {
		for (int count : List.of(0, 1, 20)) {
			String lead = leadWithChanges(count);

			assertEquals(cycles(2, count + 1), items(okDetail(lead).path("intentChanges")), count + " changes");
		}
	}

	@Test
	void detail_upToTwentyChanges_totalIsTheLength() throws Exception {
		for (int count : List.of(0, 1, 20)) {
			JsonNode total = okDetail(leadWithChanges(count)).path("intentChangesTotal");

			assertTrue(total.isIntegralNumber(), count + " changes: " + total);
			assertEquals(count, total.asInt());
		}
	}

	/** The newest 20 and the number of all. */
	@Test
	void detail_fiveHundredChanges_carriesTheNewestTwentyAndTheTotal() throws Exception {
		String lead = leadWithChanges(500);

		JsonNode detail = okDetail(lead);

		assertEquals(cycles(482, 501), items(detail.path("intentChanges")));
		assertEquals(500, detail.path("intentChangesTotal").asInt());

		changes(lead, 502, 1001);
		JsonNode later = okDetail(lead);

		assertEquals(cycles(982, 1001), items(later.path("intentChanges")));
		assertEquals(1000, later.path("intentChangesTotal").asInt());
	}

	// ==================== helpers ====================

	/** A lead of {@link #sale} with this many changes: cycle 2 is the oldest, {@code count + 1} the newest. */
	private String leadWithChanges(int count) throws Exception {
		String lead = survey.lead(leader, sale, "CONTACTED");
		changes(lead, 2, count + 1);
		return lead;
	}

	private void changes(String lead, int firstCycle, int lastCycle) {
		jdbc.batchUpdate("""
				insert into owner_lead_intent_changes (id, lead_id, from_intent, to_intent, from_price_amount,
				    from_price_unit, to_price_amount, to_price_unit, reason, basis_confirmed_on, basis_text,
				    actor_user_id, new_intent_cycle, occurred_at)
				values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
				IntStream.rangeClosed(firstCycle, lastCycle).mapToObj(cycle -> new Object[] { ROW_IDS.incrementAndGet(),
						lead, intent(cycle - 1), intent(cycle), amount(cycle - 1), unit(cycle - 1), amount(cycle),
						unit(cycle), "reason " + cycle, LocalDate.parse("2026-11-30"), "basis " + cycle,
						actor(cycle).userId(), cycle, Timestamp.from(at(cycle)) }).toList());
		jdbc.update("update owner_leads set intent_cycle = ? where id = ?", Math.max(1, lastCycle), lead);
	}

	/** What the API answers for the changes of these cycles, oldest first, every field. */
	private List<JsonNode> cycles(int first, int last) throws Exception {
		List<JsonNode> expected = new ArrayList<>();
		for (int cycle = first; cycle <= last; cycle++) {
			Map<String, Object> change = new LinkedHashMap<>();
			change.put("fromIntent", intent(cycle - 1));
			change.put("toIntent", intent(cycle));
			change.put("fromAskingPrice", price(cycle - 1));
			change.put("toAskingPrice", price(cycle));
			change.put("reason", "reason " + cycle);
			change.put("basis", Map.of("confirmedOn", "2026-11-30", "text", "basis " + cycle));
			change.put("actorUserId", actor(cycle).userId());
			change.put("actorName", actor(cycle) == sale ? "Changes Sale" : "Changes Leader");
			change.put("newIntentCycle", cycle);
			change.put("occurredAt", at(cycle).toString());
			expected.add(api.json().readTree(api.json().writeValueAsString(change)));
		}
		return expected;
	}

	private static String intent(int cycle) {
		return cycle % 2 == 0 ? "SHORT_TERM_RENT" : "LONG_TERM_RENT";
	}

	/** Every third requirement has no price; the first one is what the owner sent. */
	private static Long amount(int cycle) {
		if (cycle % 3 == 0) {
			return null;
		}
		return (cycle % 2 == 0 ? 800_000L : 12_000_000L) + 1_000L * (cycle - 1);
	}

	private static String unit(int cycle) {
		return amount(cycle) == null ? null : cycle % 2 == 0 ? "NIGHT" : "MONTH";
	}

	private static Map<String, Object> price(int cycle) {
		return amount(cycle) == null ? null : AcquisitionApiTestSupport.price(amount(cycle), unit(cycle));
	}

	private TestUser actor(int cycle) {
		return cycle % 2 == 0 ? sale : leader;
	}

	private static Instant at(int cycle) {
		return T0.plusSeconds(60L * cycle);
	}

	private JsonNode okDetail(String lead) throws Exception {
		Result result = api.get(sale, LEADS + "/" + lead);
		assertEquals(200, result.status(), result.rawBody());
		return result.body();
	}

	private static List<JsonNode> items(JsonNode array) {
		List<JsonNode> items = new ArrayList<>();
		array.forEach(items::add);
		return items;
	}
}
