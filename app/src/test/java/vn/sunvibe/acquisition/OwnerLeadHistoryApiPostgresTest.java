package vn.sunvibe.acquisition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.acquisition.AcquisitionApiTestSupport.assertSecurityBody;
import static vn.sunvibe.acquisition.AcquisitionApiTestSupport.fieldNames;

import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterAll;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * {@code /api/v1/staff/owner-leads/{leadId}/activities} end to end (SV-055, SV-245; history-pages spec HP-1 to
 * HP-17): the History in pages and the key of a note, with real logins and the lead services on PostgreSQL migrated by
 * Flyway. Long Histories are rows written by JDBC. Every lead, territory and user made here is removed afterwards.
 * Needs Docker.
 */
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
			"spring.flyway.enabled=true",
			"spring.jpa.hibernate.ddl-auto=validate",
			"app.security.rate-limit.enabled=false" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
@ExtendWith(OutputCaptureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OwnerLeadHistoryApiPostgresTest {

	private static final String LEADS = "/api/v1/staff/owner-leads";
	private static final String SON_TRA = "20263";
	private static final String UNKNOWN_LEAD = "01JZZZZZZZZZZZZZZZZZZZZZZZ";
	private static final Instant T0 = Instant.parse("2026-12-01T02:00:00Z");

	/** Phones 0932xxxxxx, apart from the other acquisition test classes. */
	private static final AtomicInteger PHONE_SEQUENCE = new AtomicInteger(1);

	/** Ids of the rows written by JDBC, far below any generated id. */
	private static final AtomicLong ROW_IDS = new AtomicLong(1_000_000);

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

	private AcquisitionApiTestSupport api;
	private final List<String> userIds = new ArrayList<>();
	private final List<String> leadIds = new ArrayList<>();

	private TestUser sale;
	private TestUser otherSale;
	private TestUser leader;
	private TestUser customer;

	@BeforeAll
	void setUp() throws Exception {
		api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder, ulidGenerator);
		sale = loggedIn("SALE");
		otherSale = loggedIn("SALE");
		leader = loggedIn("SALE_LEADER");
		customer = loggedIn("CUSTOMER");
		jdbc.update("insert into sale_territories (ward_code, user_id, assigned_by, assigned_at)"
				+ " values (?, ?, ?, now())", SON_TRA, sale.userId(), sale.userId());
	}

	@AfterAll
	void tearDown() {
		jdbc.update("delete from sale_territories where ward_code = ?", SON_TRA);
		AcquisitionApiTestSupport.deleteLeads(jdbc, leadIds);
		AcquisitionApiTestSupport.deleteUsers(jdbc, userIds);
		api.http().close();
	}

	// ==================== the History in pages ====================

	/**
	 * HP-1, HP-3: every row once, newest first, equal to the detail's. Rows 49 to 52 share one time, so the page border
	 * falls inside them; the ids of rows 100 and 101 are in the other order than their times.
	 */
	@Test
	void history_120Rows_pagesOf50NewestFirstWithoutGapOrRepeat() throws Exception {
		String lead = submit();
		// submit wrote the two newest rows, so the row at place p from the newest is minute 121 - p
		long[] ids = new long[119];
		for (int minute = 1; minute <= 118; minute++) {
			ids[minute] = ROW_IDS.incrementAndGet();
		}
		long swapped = ids[20];
		ids[20] = ids[21];
		ids[21] = swapped;
		for (int minute = 1; minute <= 118; minute++) {
			int written = minute >= 69 && minute <= 72 ? 70 : minute;
			row(ids[minute], lead, "note " + minute, T0.plusSeconds(60L * written));
		}

		List<JsonNode> read = new ArrayList<>();
		List<Integer> sizes = new ArrayList<>();
		String cursor = null;
		do {
			JsonNode page = okHistory(lead, cursor);
			assertEquals(List.of("items", "totalElements", "hasMore", "nextCursor"), fieldNames(page));
			assertEquals(120, page.path("totalElements").asInt());
			page.path("items").forEach(read::add);
			sizes.add(page.path("items").size());
			cursor = page.path("nextCursor").isNull() ? null : page.path("nextCursor").asString();
			assertEquals(cursor != null, page.path("hasMore").asBoolean());
		} while (cursor != null && sizes.size() < 5);

		assertEquals(List.of(50, 50, 20), sizes);
		assertEquals(newestFirstOfDetail(lead), read);
		assertEquals(newestFirstOfTable(lead), read);
		assertEquals("note 72", read.get(48).path("note").asString());
		assertEquals("note 69", read.get(51).path("note").asString());
		assertEquals("note 21", read.get(99).path("note").asString());
		assertEquals("note 20", read.get(100).path("note").asString());
	}

	/** HP-4: a note saved while someone pages on neither repeats nor hides a row of the next page. */
	@Test
	void history_rowAddedBetweenPages_doesNotShiftTheNextPage() throws Exception {
		String lead = submit();
		writeNotes(lead, 58);
		List<JsonNode> before = newestFirstOfDetail(lead);
		assertEquals(before, newestFirstOfTable(lead));
		JsonNode first = okHistory(lead, null);

		assertEquals(201, api.post(sale, LEADS + "/" + lead + "/activities", Map.of("note", "Mới")).status());
		JsonNode second = okHistory(lead, first.path("nextCursor").asString());

		assertEquals(before.subList(50, 60), items(second));
		assertEquals(61, second.path("totalElements").asInt());
		assertEquals("Mới", okHistory(lead, null).path("items").get(0).path("note").asString());
	}

	/** HP-5: the answer does not tell a row of another lead from one that does not exist. */
	@Test
	void history_cursorThatNamesNoRowOfTheLead_isTheSameEmptyPage() throws Exception {
		String lead = submit();
		String other = submit();
		String rowOfOther = String.valueOf(jdbc.queryForObject(
				"select max(id) from owner_lead_activities where lead_id = ?", Long.class, other));

		for (String cursor : List.of("1", rowOfOther, "9999999999999999999")) {
			JsonNode page = okHistory(lead, cursor);

			assertEquals(List.of(), items(page), cursor);
			assertEquals(2, page.path("totalElements").asInt(), cursor);
			assertEquals(false, page.path("hasMore").asBoolean(), cursor);
			assertTrue(page.path("nextCursor").isNull(), cursor);
		}
	}

	/** HP-5: the format is checked before the lead, so the answer is the same for every lead id. */
	@Test
	void history_badCursor_returns400OnCursor() throws Exception {
		String lead = submit();

		for (String cursor : List.of("abc", "", "-1", "%2B1", "12345678901234567890", "1%00", "%D9%A1")) {
			for (String id : List.of(lead, UNKNOWN_LEAD)) {
				Result result = api.get(sale, LEADS + "/" + id + "/activities?cursor=" + cursor);

				assertEquals(400, result.status(), cursor + " " + result.rawBody());
				assertEquals("VALIDATION_FAILED", result.body().path("code").asString(), result.rawBody());
				assertEquals(1, result.body().path("errors").size(), result.rawBody());
				assertEquals("cursor", result.body().path("errors").get(0).path("field").asString());
			}
		}
		assertEquals(0, accessLogs(lead));
	}

	/** HP-6, acquisition-owner-lead-queue BR-2: the lead of another SALE answers like one that does not exist. */
	@Test
	void history_leadOfAnotherSale_isTheMissingIdAnswerAndWritesNoLog() throws Exception {
		String lead = submit();

		Result hidden = api.get(otherSale, LEADS + "/" + lead + "/activities");
		Result missing = api.get(otherSale, LEADS + "/" + UNKNOWN_LEAD + "/activities");

		assertEquals(404, hidden.status(), hidden.rawBody());
		assertEquals(404, missing.status(), missing.rawBody());
		assertEquals(withoutCorrelationId(missing.body()), withoutCorrelationId(hidden.body()));
		assertEquals(0, accessLogs(lead));
		assertEquals(200, api.get(leader, LEADS + "/" + lead + "/activities").status());
	}

	/** HP-6: who may not open a lead may not read its History. */
	@Test
	void history_withoutTokenOrRole_returns401And403() throws Exception {
		String lead = submit();

		assertSecurityBody(api.get(null, LEADS + "/" + lead + "/activities"), 401);
		assertSecurityBody(api.get(customer, LEADS + "/" + lead + "/activities"), 403);
		assertEquals(0, accessLogs(lead));
	}

	/** HP-7, acquisition-owner-lead-queue BR-7: notes may hold personal data, so each read is recorded. */
	@Test
	void history_eachRead_writesOneAccessLogRow() throws Exception {
		String lead = submit();

		okHistory(lead, null);
		okHistory(lead, "1");

		assertEquals(2, accessLogs(lead));
		assertEquals(List.of(sale.userId()), jdbc.queryForList(
				"select distinct user_id from owner_lead_access_logs where lead_id = ?", String.class, lead));
	}

	/** History-pages spec 3.1: the four fields are required, only the cursor may be null, and the cursor is a string. */
	@Test
	void history_contract_requiresTheFourFields() throws Exception {
		JsonNode contract = api.get(null, "/v3/api-docs").body();

		JsonNode operation = contract.path("paths").path(LEADS + "/{leadId}/activities").path("get");
		assertEquals("getOwnerLeadHistory", operation.path("operationId").asString());
		assertEquals(Set.of("200", "400", "401", "403", "404"), Set.copyOf(fieldNames(operation.path("responses"))));
		JsonNode page = contract.path("components").path("schemas").path("LeadActivityPageResponse");
		Set<String> required = new HashSet<>();
		page.path("required").forEach(name -> required.add(name.asString()));
		assertEquals(Set.of("items", "totalElements", "hasMore", "nextCursor"), required);
		assertEquals(required, Set.copyOf(fieldNames(page.path("properties"))));
		String cursor = page.path("properties").path("nextCursor").toString();
		assertTrue(cursor.contains("null") && cursor.contains("string"), cursor);
		assertEquals("#/components/schemas/LeadActivityResponse",
				page.path("properties").path("items").path("items").path("$ref").asString());
	}

	// ==================== an ended call-back ====================

	/**
	 * acquisition-owner-lead-queue-ui DS-7: a note that names the lead's call-back time ends it; the answer of the note,
	 * the detail and the History page name the ended time. The same note sent again is answered with the first one (DS-9b).
	 */
	@Test
	void note_endedTime_clearsTheLeadAndNamesItInTheHistory() throws Exception {
		String lead = submit();
		String callBack = "2027-01-20T03:00:00.123456Z";
		assertEquals(201, note(sale, lead, null, Map.of("note", "Hẹn gọi lại", "nextActionAt", callBack)).status());
		Map<String, Object> body = Map.of("note", "Đã gọi", "completedNextActionAt", callBack);

		Result ended = note(sale, lead, "ended-key-0001", body);
		Result replay = note(sale, lead, "ended-key-0001", body);

		assertEquals(201, ended.status(), ended.rawBody());
		JsonNode entry = ended.body().path("activity");
		assertEquals(callBack, entry.path("completedNextActionAt").asString());
		assertTrue(entry.path("nextActionAt").isNull());
		assertTrue(ended.body().path("lead").path("nextActionAt").isNull());
		assertEquals(2, ended.body().path("lead").path("version").asInt());
		assertEquals(entry, okHistory(lead, null).path("items").get(0));
		assertEquals(entry, newestFirstOfDetail(lead).get(0));
		assertTrue(api.get(sale, LEADS + "/" + lead).body().path("nextActionAt").isNull());
		assertEquals("true", replay.header("Idempotent-Replayed"));
		assertEquals(ended.body(), replay.body());
		assertEquals(2, notes(lead));
	}

	/** acquisition-owner-lead-queue-ui DS-7: a call-back the person never saw stays, and the entry names none. */
	@Test
	void note_endedTimeOfAnotherValue_savesTheEntryAndKeepsTheLead() throws Exception {
		String lead = submit();
		assertEquals(201, note(sale, lead, null,
				Map.of("note", "Hẹn gọi lại", "nextActionAt", "2027-01-20T03:00:00Z")).status());

		Result result = note(sale, lead, null,
				Map.of("note", "Đã gọi", "completedNextActionAt", "2027-01-20T02:00:00Z"));

		assertEquals(201, result.status(), result.rawBody());
		assertTrue(result.body().path("activity").path("completedNextActionAt").isNull());
		assertEquals("2027-01-20T03:00:00Z", result.body().path("lead").path("nextActionAt").asString());
		assertEquals(1, result.body().path("lead").path("version").asInt());
	}

	// ==================== the key of a note ====================

	/**
	 * HP-9: the second answer is the first note, equal in every field, also to the row the detail and the History read
	 * back. The next action has nine digits after the second; the database keeps six.
	 */
	@Test
	void note_sameKeyTwice_savesOneRowAndMarksTheReplay() throws Exception {
		String lead = submit();
		Map<String, Object> body = Map.of("note", "Gọi không nghe máy",
				"nextActionAt", "2027-01-20T03:00:00.123456789Z");

		Result first = note(sale, lead, "retry-key-0001", body);
		Result second = note(sale, lead, "retry-key-0001", body);

		assertEquals(201, first.status(), first.rawBody());
		assertNull(first.header("Idempotent-Replayed"));
		assertEquals(201, second.status(), second.rawBody());
		assertEquals("true", second.header("Idempotent-Replayed"));
		assertEquals(first.body(), second.body());
		assertEquals("2027-01-20T03:00:00.123456Z", first.body().path("activity").path("nextActionAt").asString());
		assertEquals(1, notes(lead));
		assertEquals(first.body().path("activity"), okHistory(lead, null).path("items").get(0));
		assertEquals(first.body().path("activity"), newestFirstOfDetail(lead).get(0));
	}

	/** HP-11: nothing is saved, and the answer names neither the key nor the note. */
	@Test
	void note_sameKeyOtherBody_returns409KeyReused() throws Exception {
		String lead = submit();
		assertEquals(201, note(sale, lead, "other-body-0001", Map.of("note", "Đã gọi")).status());

		assertKeyReused(note(sale, lead, "other-body-0001", Map.of("note", "Đã nhắn tin")), "other-body-0001");
		assertKeyReused(note(sale, lead, "other-body-0001",
				Map.of("note", "Đã gọi", "nextActionAt", "2027-01-20T03:00:00Z")), "other-body-0001");

		assertEquals(1, notes(lead));
	}

	/** Spec section 4: the log names neither a key nor a note, whatever becomes of the request. */
	@Test
	void note_withKey_logsNeitherKeyNorNote(CapturedOutput output) throws Exception {
		String lead = submit();
		int start = output.getAll().length();
		LoggerFactory.getLogger(getClass()).info("Nhật ký ghi được");

		assertEquals(201, note(sale, lead, "logged-key-0001", Map.of("note", "Chủ nhà đi vắng")).status());
		assertEquals(201, note(sale, lead, "logged-key-0001", Map.of("note", "Chủ nhà đi vắng")).status());
		assertEquals(409, note(sale, lead, "logged-key-0001", Map.of("note", "Chủ nhà đã về")).status());
		assertEquals(400, note(sale, lead, "logged-key-0001;", Map.of("note", "Chủ nhà đi vắng")).status());

		String logs = output.getAll().substring(start);
		assertTrue(logs.contains("Nhật ký ghi được"), "the capture misses logger output or its accents");
		assertFalse(logs.contains("logged-key-0001"), logs);
		assertFalse(logs.contains("Chủ nhà"), logs);
	}

	@Test
	void note_sameKeyOnAnotherLead_returns409KeyReused() throws Exception {
		String lead = submit();
		String other = submit();
		assertEquals(201, note(sale, lead, "other-lead-0001", Map.of("note", "Đã gọi")).status());

		assertKeyReused(note(sale, other, "other-lead-0001", Map.of("note", "Đã gọi")), "other-lead-0001");

		assertEquals(0, notes(other));
	}

	/** HP-12: the key belongs to its sender. */
	@Test
	void note_sameKeyByTwoUsers_savesTwoRows() throws Exception {
		String lead = submit();

		Result ofSale = note(sale, lead, "two-users-0001", Map.of("note", "Đã gọi"));
		Result ofLeader = note(leader, lead, "two-users-0001", Map.of("note", "Đã gọi"));

		assertEquals(201, ofSale.status(), ofSale.rawBody());
		assertEquals(201, ofLeader.status(), ofLeader.rawBody());
		assertNull(ofLeader.header("Idempotent-Replayed"));
		assertEquals(leader.userId(), ofLeader.body().path("activity").path("actorUserId").asString());
		assertEquals(2, notes(lead));
	}

	/** HP-13: the note was saved before the lead was closed, so the retry succeeds and shows the lead as it is now. */
	@Test
	void note_replayAfterClose_returns201WithTheClosedLead() throws Exception {
		String lead = submit();
		assertEquals(201, note(sale, lead, "closed-0001", Map.of("note", "Đã gọi")).status());
		assertEquals(200, api.post(sale, LEADS + "/" + lead + "/status-changes",
				Map.of("toStatus", "REJECTED", "expectedVersion", 0, "reason", "Không cho thuê nữa")).status());

		Result replay = note(sale, lead, "closed-0001", Map.of("note", "Đã gọi"));
		Result fresh = note(sale, lead, "closed-0002", Map.of("note", "Đã gọi"));

		assertEquals(201, replay.status(), replay.rawBody());
		assertEquals("true", replay.header("Idempotent-Replayed"));
		assertEquals("REJECTED", replay.body().path("lead").path("status").asString());
		assertEquals(409, fresh.status(), fresh.rawBody());
		assertEquals("INVALID_STATE_TRANSITION", fresh.body().path("code").asString());
	}

	/** HP-13, acquisition-owner-lead-queue BR-2: the former SALE learns nothing more about the lead, key or not. */
	@Test
	void note_replayAfterReassignment_isTheMissingIdAnswer() throws Exception {
		String lead = submit();
		assertEquals(201, note(sale, lead, "moved-0001", Map.of("note", "Đã gọi")).status());
		assertEquals(200, api.post(leader, LEADS + "/" + lead + "/assign",
				Map.of("assigneeUserId", otherSale.userId(), "expectedVersion", 0)).status());

		Result hidden = note(sale, lead, "moved-0001", Map.of("note", "Đã gọi"));
		Result missing = note(sale, UNKNOWN_LEAD, "moved-0002", Map.of("note", "Đã gọi"));

		assertEquals(404, hidden.status(), hidden.rawBody());
		assertEquals(withoutCorrelationId(missing.body()), withoutCorrelationId(hidden.body()));
	}

	/** HP-15: the value is refused and not repeated; a bad body is answered first. */
	@Test
	void note_badKey_returns400OnTheHeader() throws Exception {
		String lead = submit();

		for (String key : List.of("short", "a".repeat(65), "with space 01", "semi;colon-01")) {
			Result result = note(sale, lead, key, Map.of("note", "Đã gọi"));

			assertEquals(400, result.status(), result.rawBody());
			assertEquals("VALIDATION_FAILED", result.body().path("code").asString(), result.rawBody());
			assertEquals(1, result.body().path("errors").size(), result.rawBody());
			assertEquals("Idempotency-Key", result.body().path("errors").get(0).path("field").asString());
			assertFalse(result.rawBody().contains(key), result.rawBody());
		}
		Result twoKeys = api.send(api.request(sale, LEADS + "/" + lead + "/activities")
				.header("Content-Type", "application/json").header("Idempotency-Key", "first-key-0001")
				.header("Idempotency-Key", "second-key-0001")
				.POST(HttpRequest.BodyPublishers.ofString("{\"note\":\"x\"}")).build());
		assertEquals(400, twoKeys.status(), twoKeys.rawBody());
		assertEquals("Idempotency-Key", twoKeys.body().path("errors").get(0).path("field").asString());
		assertEquals("note", note(sale, lead, "short", Map.of("note", " ")).body().path("errors").get(0).path("field")
				.asString());
		assertEquals(0, notes(lead));
	}

	/** HP-17: after 24 hours the key names nothing any more, also when the daily job has not run yet. */
	@Test
	void note_keyOlderThan24h_savesANewRow() throws Exception {
		String lead = submit();
		Map<String, Object> body = Map.of("note", "Đã gọi", "nextActionAt", "2027-01-20T03:00:00Z");
		assertEquals(201, note(sale, lead, "expired-0001", body).status());
		assertEquals(1, jdbc.update("update owner_lead_note_idempotency_keys set created_at = ?"
				+ " where user_id = ? and idempotency_key = 'expired-0001'",
				Timestamp.from(Instant.now().minusSeconds(25 * 3600)), sale.userId()));

		Result later = note(sale, lead, "expired-0001", body);
		Result replay = note(sale, lead, "expired-0001", body);

		assertEquals(201, later.status(), later.rawBody());
		assertNull(later.header("Idempotent-Replayed"));
		assertEquals(2, later.body().path("lead").path("version").asInt());
		assertEquals("true", replay.header("Idempotent-Replayed"));
		assertEquals(later.body().path("activity"), replay.body().path("activity"));
		assertEquals(2, notes(lead));
	}

	/** HP-16: no key, no key row. */
	@Test
	void note_withoutKey_leavesNoKeyRow() throws Exception {
		String lead = submit();

		assertEquals(201, note(sale, lead, null, Map.of("note", "Đã gọi")).status());
		assertEquals(201, note(sale, lead, "with-key-0001", Map.of("note", "Đã gọi")).status());

		assertEquals(1, count("select count(*) from owner_lead_note_idempotency_keys k"
				+ " join owner_lead_activities a on a.id = k.activity_id where a.lead_id = ?", lead));
		assertEquals(2, notes(lead));
	}

	/** History-pages spec 3.2: the header is optional and the replay is documented. */
	@Test
	void note_contract_documentsTheOptionalKeyAndTheReplay() throws Exception {
		JsonNode operation = api.get(null, "/v3/api-docs").body().path("paths")
				.path(LEADS + "/{leadId}/activities").path("post");

		List<String> parameters = new ArrayList<>();
		operation.path("parameters").forEach(parameter -> parameters.add(parameter.path("in").asString() + " "
				+ parameter.path("name").asString() + " " + parameter.path("required").asBoolean()));
		assertEquals(List.of("path leadId true", "header Idempotency-Key false"), parameters);
		assertTrue(operation.path("responses").path("201").path("headers").has("Idempotent-Replayed"));
		String conflicts = operation.path("responses").path("409").path("description").asString();
		assertTrue(conflicts.contains("IDEMPOTENCY_KEY_REUSED"), conflicts);
		assertTrue(conflicts.contains("send it again with the same key"), conflicts);
	}

	// ==================== Helpers ====================

	private Result note(TestUser caller, String leadId, String keyOrNull, Map<String, Object> body) throws Exception {
		HttpRequest.Builder request = api.request(caller, LEADS + "/" + leadId + "/activities")
				.header("Content-Type", "application/json");
		if (keyOrNull != null) {
			request.header("Idempotency-Key", keyOrNull);
		}
		return api.send(request.POST(HttpRequest.BodyPublishers.ofString(api.json().writeValueAsString(body),
				StandardCharsets.UTF_8)).build());
	}

	private static void assertKeyReused(Result result, String key) {
		assertEquals(409, result.status(), result.rawBody());
		assertEquals("IDEMPOTENCY_KEY_REUSED", result.body().path("code").asString(), result.rawBody());
		assertEquals(0, result.body().path("errors").size(), result.rawBody());
		for (String sent : List.of(key, "Đã gọi", "Đã nhắn tin")) {
			assertFalse(result.rawBody().contains(sent), result.rawBody());
		}
	}

	private int notes(String leadId) {
		return count("select count(*) from owner_lead_activities where lead_id = ? and type = 'NOTE_ADDED'", leadId);
	}

	private TestUser loggedIn(String role) throws Exception {
		TestUser user = api.createUser(UserStatus.ACTIVE, role);
		userIds.add(user.userId());
		return api.logIn(user);
	}

	/** A lead of {@link #sale}; its History has two rows, the submission and the assignment. */
	private String submit() throws Exception {
		String digits = "0932" + String.format("%06d", PHONE_SEQUENCE.getAndIncrement());
		String leadId = AcquisitionApiTestSupport.leadId(jdbc,
				api.submitLead(SON_TRA, digits, PHONE_SEQUENCE.get() + " Ngô Quyền"));
		leadIds.add(leadId);
		return leadId;
	}

	private void writeNotes(String leadId, int count) {
		for (int minute = 1; minute <= count; minute++) {
			row(ROW_IDS.incrementAndGet(), leadId, "note " + minute, T0.plusSeconds(60L * minute));
		}
	}

	private void row(long id, String leadId, String note, Instant occurredAt) {
		jdbc.update("insert into owner_lead_activities (id, lead_id, type, actor_user_id, note, occurred_at)"
				+ " values (?, ?, 'NOTE_ADDED', ?, ?, ?)", id, leadId, sale.userId(), note, Timestamp.from(occurredAt));
	}

	private JsonNode okHistory(String leadId, String cursorOrNull) throws Exception {
		Result result = api.get(sale, LEADS + "/" + leadId + "/activities"
				+ (cursorOrNull == null ? "" : "?cursor=" + cursorOrNull));
		assertEquals(200, result.status(), result.rawBody());
		return result.body();
	}

	/** Every field of the answer, read from the rows and the names of their users, newest first. */
	private List<JsonNode> newestFirstOfTable(String leadId) throws Exception {
		List<JsonNode> rows = new ArrayList<>();
		for (Map<String, Object> row : jdbc.queryForList("""
				select a.*, actor.full_name as actor_name, old.full_name as from_name, holder.full_name as to_name
				from owner_lead_activities a
				left join users actor on actor.id = a.actor_user_id
				left join users old on old.id = a.from_assignee_id
				left join users holder on holder.id = a.to_assignee_id
				where a.lead_id = ? order by a.occurred_at desc, a.id desc""", leadId)) {
			Map<String, Object> entry = new LinkedHashMap<>();
			entry.put("type", row.get("type"));
			entry.put("actorUserId", row.get("actor_user_id"));
			entry.put("actorName", row.get("actor_name"));
			entry.put("fromStatus", row.get("from_status"));
			entry.put("toStatus", row.get("to_status"));
			entry.put("fromAssigneeId", row.get("from_assignee_id"));
			entry.put("fromAssigneeName", row.get("from_name"));
			entry.put("toAssigneeId", row.get("to_assignee_id"));
			entry.put("toAssigneeName", row.get("to_name"));
			entry.put("note", row.get("note"));
			entry.put("nextActionAt", instant(row.get("next_action_at")));
			entry.put("completedNextActionAt", instant(row.get("completed_next_action_at")));
			entry.put("occurredAt", instant(row.get("occurred_at")));
			entry.put("referenceId", row.get("reference_id"));
			entry.put("referenceNo", row.get("reference_no"));
			entry.put("referenceDetail", row.get("reference_detail"));
			rows.add(api.json().readTree(api.json().writeValueAsString(entry)));
		}
		return rows;
	}

	private static String instant(Object timestampOrNull) {
		return timestampOrNull == null ? null : ((Timestamp) timestampOrNull).toInstant().toString();
	}

	private List<JsonNode> newestFirstOfDetail(String leadId) throws Exception {
		Result result = api.get(sale, LEADS + "/" + leadId);
		assertEquals(200, result.status(), result.rawBody());
		List<JsonNode> rows = new ArrayList<>();
		result.body().path("activities").forEach(rows::add);
		return rows.reversed();
	}

	private static List<JsonNode> items(JsonNode page) {
		List<JsonNode> items = new ArrayList<>();
		page.path("items").forEach(items::add);
		return items;
	}

	private static JsonNode withoutCorrelationId(JsonNode body) {
		ObjectNode copy = ((ObjectNode) body).deepCopy();
		copy.remove("correlationId");
		return copy;
	}

	private int accessLogs(String leadId) {
		return count("select count(*) from owner_lead_access_logs where lead_id = ?", leadId);
	}

	private int count(String sql, Object... args) {
		Integer count = jdbc.queryForObject(sql, Integer.class, args);
		return count == null ? 0 : count;
	}
}
