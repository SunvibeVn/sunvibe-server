package vn.sunvibe.acquisition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.acquisition.AcquisitionApiTestSupport.assertSecurityBody;
import static vn.sunvibe.acquisition.AcquisitionApiTestSupport.fieldNames;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import tools.jackson.databind.node.ObjectNode;
import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.SurveyApiTestSupport;
import vn.sunvibe.survey.core.domain.policy.common.SurveyTimeRules;

/**
 * The requirement changes of a lead as staff read them (survey-schedule US-5, BR-8): the newest 20 with their number in
 * the detail, the older ones in pages. The changes are rows written by JDBC, one a minute. Needs Docker.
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
	private static final String UNKNOWN_LEAD = "01JZZZZZZZZZZZZZZZZZZZZZZZ";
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
	private TestUser otherSale;
	private TestUser leader;
	private TestUser customer;

	@BeforeAll
	void setUp() throws Exception {
		api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder, ulidGenerator);
		survey = new SurveyApiTestSupport(api, jdbc, "0373");
		sale = survey.user("Changes Sale", "SALE");
		otherSale = survey.user("Changes Other Sale", "SALE");
		leader = survey.user("Changes Leader", "SALE_LEADER");
		customer = survey.user("Changes Customer", "CUSTOMER");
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

	// ==================== the older ones ====================

	/** survey-schedule BR-8, US-5 AC-2: every change can be read, the first price of the owner in the last one. */
	@Test
	void older_45Changes_theDetailAndTwoPagesGiveEachOnce() throws Exception {
		String lead = leadWithChanges(45);
		List<JsonNode> read = new ArrayList<>(items(okDetail(lead).path("intentChanges")).reversed());

		JsonNode first = okOlder(lead, read.getLast().path("newIntentCycle").asInt());
		read.addAll(items(first.path("items")));
		JsonNode last = okOlder(lead, read.getLast().path("newIntentCycle").asInt());
		read.addAll(items(last.path("items")));

		assertEquals(List.of("items", "hasMore"), fieldNames(first));
		assertEquals(20, first.path("items").size());
		assertTrue(first.path("hasMore").asBoolean());
		assertEquals(5, last.path("items").size());
		assertFalse(last.path("hasMore").asBoolean(true));
		assertEquals(cycles(2, 46).reversed(), read);
		assertEquals(12_000_000, read.getLast().path("fromAskingPrice").path("amount").asLong());
	}

	@Test
	void older_40And21Changes_areOnePageWithoutMore() throws Exception {
		for (int count : List.of(40, 21)) {
			JsonNode page = okOlder(leadWithChanges(count), count - 18);

			assertEquals(cycles(2, count - 19).reversed(), items(page.path("items")), count + " changes");
			assertFalse(page.path("hasMore").asBoolean(true), count + " changes");
		}
	}

	@Test
	void older_nothingBefore_isAnEmptyPage() throws Exception {
		String lead = leadWithChanges(1);

		for (int beforeCycle : List.of(1, 2)) {
			JsonNode page = okOlder(lead, beforeCycle);

			assertEquals(List.of(), items(page.path("items")));
			assertFalse(page.path("hasMore").asBoolean(true));
		}
	}

	@Test
	void older_changeRecordedBetweenPages_movesNoRow() throws Exception {
		String lead = leadWithChanges(44);
		assertEquals(cycles(6, 25).reversed(), items(okOlder(lead, 26).path("items")));

		Result recorded = api.post(leader, path(lead), change(lead));

		assertEquals(200, recorded.status(), recorded.rawBody());
		assertEquals(cycles(2, 5).reversed(), items(okOlder(lead, 6).path("items")));
		JsonNode detail = okDetail(lead);
		assertEquals(45, detail.path("intentChangesTotal").asInt());
		assertEquals(46, detail.path("intentChanges").path(19).path("newIntentCycle").asInt());
	}

	@Test
	void older_badBeforeCycle_returns400OnBeforeCycle() throws Exception {
		String lead = leadWithChanges(1);

		for (String query : List.of("", "?beforeCycle=", "?beforeCycle=0", "?beforeCycle=-1", "?beforeCycle=abc",
				"?beforeCycle=2147483648")) {
			for (String id : List.of(lead, UNKNOWN_LEAD)) {
				Result result = api.get(sale, path(id) + query);

				assertEquals(400, result.status(), query + " " + result.rawBody());
				assertEquals("VALIDATION_FAILED", result.body().path("code").asString(), result.rawBody());
				assertEquals(1, result.body().path("errors").size(), result.rawBody());
				assertEquals("beforeCycle", result.body().path("errors").get(0).path("field").asString());
			}
		}
		assertEquals(0, accessLogs(lead));
	}

	@Test
	void older_withoutTokenOrRole_returns401And403() throws Exception {
		String lead = leadWithChanges(1);

		assertSecurityBody(api.get(null, path(lead) + "?beforeCycle=3"), 401);
		assertSecurityBody(api.get(null, path(lead) + "?beforeCycle=abc"), 401);
		assertSecurityBody(api.get(customer, path(lead) + "?beforeCycle=3"), 403);
		assertEquals(0, accessLogs(lead));
	}

	/** acquisition-owner-lead-queue BR-1, BR-2: the lead of another SALE answers like one that does not exist. */
	@Test
	void older_leadOfAnotherSale_isTheMissingIdAnswerAndWritesNoLog() throws Exception {
		String lead = leadWithChanges(1);

		Result hidden = api.get(otherSale, path(lead) + "?beforeCycle=3");
		Result missing = api.get(otherSale, path(UNKNOWN_LEAD) + "?beforeCycle=3");

		assertEquals(404, hidden.status(), hidden.rawBody());
		assertEquals(404, missing.status(), missing.rawBody());
		assertEquals(withoutCorrelationId(missing.body()), withoutCorrelationId(hidden.body()));
		assertEquals(0, accessLogs(lead));
		assertEquals(200, api.get(leader, path(lead) + "?beforeCycle=3").status());
	}

	/** survey-schedule BR-5: reason and basis are private survey content, so each read is recorded. */
	@Test
	void older_eachRead_writesOneAccessLogRow() throws Exception {
		String lead = leadWithChanges(1);
		Instant before = Instant.now().minusSeconds(60);

		okOlder(lead, 3);
		okOlder(lead, 2);

		List<Map<String, Object>> rows = jdbc.queryForList(
				"select user_id, accessed_at from owner_lead_access_logs where lead_id = ?", lead);
		assertEquals(2, rows.size());
		for (Map<String, Object> row : rows) {
			assertEquals(sale.userId(), row.get("user_id"));
			assertTrue(((Timestamp) row.get("accessed_at")).toInstant().isAfter(before), row.toString());
		}
	}

	/** survey-schedule BR-5: without its access-log row the read answers the general error and no data. */
	@Test
	void older_accessLogRefused_answers500WithoutData() throws Exception {
		String lead = leadWithChanges(1);
		jdbc.execute("create or replace function refuse_changes_log() returns trigger language plpgsql as"
				+ " $$ begin raise exception 'Test double: the access log insert failed.'; end $$");
		Result refused;
		try {
			jdbc.execute("create trigger refuse_changes_log before insert on owner_lead_access_logs for each row when"
					+ " (new.lead_id = '" + lead + "') execute function refuse_changes_log()");
			refused = api.get(sale, path(lead) + "?beforeCycle=3");
		} finally {
			jdbc.execute("drop function refuse_changes_log() cascade");
		}

		assertEquals(500, refused.status(), refused.rawBody());
		assertEquals(Set.of("code", "message", "errors", "correlationId"), Set.copyOf(fieldNames(refused.body())));
		assertEquals("INTERNAL_ERROR", refused.body().path("code").asString());
		assertEquals(0, refused.body().path("errors").size(), refused.rawBody());
		assertFalse(refused.rawBody().contains("reason 2") || refused.rawBody().contains("basis 2"));
		assertEquals(0, accessLogs(lead));
		assertTrue(okOlder(lead, 3).toString().contains("reason 2"), "the read answers what was looked for");
	}

	@Test
	void older_contract_requiresBothFields() throws Exception {
		JsonNode contract = api.get(null, "/v3/api-docs").body();

		JsonNode operation = contract.path("paths").path(LEADS + "/{leadId}/intent-changes").path("get");
		assertEquals("getOwnerLeadIntentChanges", operation.path("operationId").asString());
		assertEquals(Set.of("200", "400", "401", "403", "404"), Set.copyOf(fieldNames(operation.path("responses"))));
		JsonNode beforeCycle = items(operation.path("parameters")).stream()
				.filter(parameter -> "beforeCycle".equals(parameter.path("name").asString())).findFirst().orElseThrow();
		assertTrue(beforeCycle.path("required").asBoolean(), beforeCycle.toString());
		assertEquals("integer", beforeCycle.path("schema").path("type").asString());
		assertEquals(1, beforeCycle.path("schema").path("minimum").asInt());
		JsonNode page = contract.path("components").path("schemas").path("LeadIntentChangePageResponse");
		assertEquals(Set.of("items", "hasMore"), Set.copyOf(fieldNames(page.path("properties"))));
		assertEquals(Set.of("items", "hasMore"),
				Set.copyOf(items(page.path("required")).stream().map(JsonNode::asString).toList()));
		assertEquals("#/components/schemas/LeadIntentChange",
				page.path("properties").path("items").path("items").path("$ref").asString());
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

	private Map<String, Object> change(String lead) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("newIntent", "SHORT_TERM_RENT");
		body.put("askingPrice", null);
		body.put("reason", "Short stays again");
		body.put("basis", Map.of("confirmedOn", SurveyTimeRules.vietnamDate(Instant.now()).toString(),
				"text", "Owner said so"));
		body.put("expectedVersion", survey.version(lead));
		return body;
	}

	private static String path(String lead) {
		return LEADS + "/" + lead + "/intent-changes";
	}

	private JsonNode okOlder(String lead, int beforeCycle) throws Exception {
		Result result = api.get(sale, path(lead) + "?beforeCycle=" + beforeCycle);
		assertEquals(200, result.status(), result.rawBody());
		return result.body();
	}

	private int accessLogs(String lead) {
		return jdbc.queryForObject("select count(*) from owner_lead_access_logs where lead_id = ?", Integer.class,
				lead);
	}

	private static JsonNode withoutCorrelationId(JsonNode body) {
		ObjectNode copy = ((ObjectNode) body).deepCopy();
		copy.remove("correlationId");
		return copy;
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
