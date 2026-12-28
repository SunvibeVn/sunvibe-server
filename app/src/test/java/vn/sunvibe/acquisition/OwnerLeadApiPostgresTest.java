package vn.sunvibe.acquisition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.acquisition.AcquisitionApiTestSupport.assertSecurityBody;
import static vn.sunvibe.acquisition.AcquisitionApiTestSupport.fieldNames;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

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
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * {@code /api/v1/staff/owner-leads} end to end (acquisition-owner-lead-queue spec 6, 7; Q9-3..Q9-9, Q9-11, Q9-17,
 * W9-18): real logins through the security chain and the role hierarchy, leads sent through the public intake form
 * (so they carry consent, history, duplicate candidates and auto-assignment), the lead services on PostgreSQL migrated
 * by Flyway. Territories are rows written by JDBC: Sơn Trà to sale1, Ngũ Hành Sơn to sale2, An Hải and Hòa Khánh to
 * nobody (their leads stay NEW). Every lead, territory and user made here is removed afterwards. Needs Docker.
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
class OwnerLeadApiPostgresTest {

	private static final String LEADS = "/api/v1/staff/owner-leads";
	private static final String TERRITORIES = "/api/v1/staff/sale-territories";
	private static final String SON_TRA = "20263";
	private static final String NGU_HANH_SON = "20285";
	private static final String AN_HAI = "20275";
	private static final String HOA_KHANH = "20200";
	private static final List<String> SUMMARY_FIELDS = List.of("id", "requestCode", "status", "intent", "contactName",
			"provinceCode", "wardCode", "wardName", "propertyType", "assignedUserId", "assignedUserName", "nextActionAt",
			"possibleDuplicate", "createdAt", "lastActivityAt", "version");
	private static final Set<String> OPEN_MOVES_OF_ASSIGNED =
			Set.of("CONTACTED", "ON_HOLD", "DUPLICATE", "REJECTED", "WITHDRAWN");
	private static final Set<String> CLOSING = Set.of("DUPLICATE", "REJECTED", "WITHDRAWN");
	private static final Instant NEXT_ACTION = Instant.parse("2026-11-20T03:00:00Z");

	/** Phones 0961xxxxxx, apart from the other acquisition test classes. */
	private static final AtomicInteger PHONE_SEQUENCE = new AtomicInteger(1);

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

	private TestUser sale1;
	private TestUser sale2;
	private TestUser saleLeader;
	private TestUser salesManager;
	private TestUser admin;
	private TestUser superAdmin;
	private TestUser customer;
	private TestUser lockedSale;
	private TestUser roleless;
	/** LISTING_REVIEWER, OWNER, CUSTOMER, EMPLOYEE, MANAGER, LEADER: no access at all (Q9-3). */
	private final Map<String, TestUser> otherRoles = new LinkedHashMap<>();

	@BeforeAll
	void setUp() throws Exception {
		api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder, ulidGenerator);
		sale1 = loggedIn("SALE");
		sale2 = loggedIn("SALE");
		saleLeader = loggedIn("SALE_LEADER");
		salesManager = loggedIn("SALES_MANAGER");
		admin = loggedIn("ADMIN");
		superAdmin = loggedIn("SUPER_ADMIN");
		for (String role : List.of("LISTING_REVIEWER", "OWNER", "CUSTOMER", "EMPLOYEE", "MANAGER", "LEADER")) {
			otherRoles.put(role, loggedIn(role));
		}
		customer = otherRoles.get("CUSTOMER");
		lockedSale = created(UserStatus.LOCK, "SALE");
		roleless = created(UserStatus.ACTIVE);

		territory(SON_TRA, sale1);
		territory(NGU_HANH_SON, sale2);
	}

	@AfterAll
	void tearDown() {
		jdbc.update("delete from sale_territories where ward_code in (?, ?)", SON_TRA, NGU_HANH_SON);
		AcquisitionApiTestSupport.deleteLeads(jdbc, leadIds);
		AcquisitionApiTestSupport.deleteUsers(jdbc, userIds);
		api.http().close();
	}

	// ==================== Q9-3: list and who may call ====================

	/** Q9-3: a SALE's list holds only the leads assigned to them, with or without scope=mine. */
	@Test
	void list_sale_mine_returnsOnlyOwnLeads() throws Exception {
		String own = submit(SON_TRA);
		String other = submit(NGU_HANH_SON);
		String unassigned = submit(AN_HAI);

		for (String query : List.of("?size=100", "?scope=mine&size=100")) {
			Result result = api.get(sale1, LEADS + query);

			assertEquals(200, result.status(), result.rawBody());
			List<String> ids = ids(result);
			assertTrue(ids.contains(own), query);
			assertFalse(ids.contains(other), query);
			assertFalse(ids.contains(unassigned), query);
			result.body().path("items").forEach(item ->
					assertEquals(sale1.userId(), item.path("assignedUserId").asString()));
		}
	}

	/**
	 * Q9-3, acquisition-owner-lead-queue US-2 AC-1: a SALE asking for the unassigned leads or the whole queue gets the
	 * security 403.
	 */
	@Test
	void list_sale_unassignedOrAll_returns403() throws Exception {
		assertSecurityBody(api.get(sale1, LEADS + "?scope=unassigned"), 403);
		assertSecurityBody(api.get(sale1, LEADS + "?scope=all"), 403);
	}

	/** Q9-3: SALE_LEADER, SALES_MANAGER and ADMIN see every lead; unassigned means status NEW only. */
	@Test
	void list_leaders_andAdmin_seeAllAndUnassigned() throws Exception {
		String ofSale1 = submit(SON_TRA);
		String ofSale2 = submit(NGU_HANH_SON);
		String unassigned = submit(AN_HAI);

		for (TestUser caller : List.of(saleLeader, salesManager, admin)) {
			List<String> all = ids(okList(caller, "?scope=all&size=100"));
			assertTrue(all.containsAll(List.of(ofSale1, ofSale2, unassigned)), caller.toString());

			Result open = okList(caller, "?scope=unassigned&size=100");
			List<String> unassignedIds = ids(open);
			assertTrue(unassignedIds.contains(unassigned), caller.toString());
			assertFalse(unassignedIds.contains(ofSale1) || unassignedIds.contains(ofSale2), caller.toString());
			open.body().path("items").forEach(item -> assertEquals("NEW", item.path("status").asString()));

			List<String> mine = ids(okList(caller, "?size=100"));
			assertFalse(mine.contains(ofSale1) || mine.contains(ofSale2) || mine.contains(unassigned),
					caller.toString());
		}
	}

	/** SUPER_ADMIN passes every staff rule through the role hierarchy and sees what ADMIN sees. */
	@Test
	void list_superAdmin_actsAsAdmin() throws Exception {
		String ofSale1 = submit(SON_TRA);
		String unassigned = submit(AN_HAI);

		assertTrue(ids(okList(superAdmin, "?scope=all&size=100")).containsAll(List.of(ofSale1, unassigned)));
		assertTrue(ids(okList(superAdmin, "?scope=unassigned&size=100")).contains(unassigned));
		assertEquals(200, api.get(superAdmin, LEADS + "/" + ofSale1).status());
		Result assigned = api.post(superAdmin, LEADS + "/" + unassigned + "/assign",
				Map.of("assigneeUserId", sale1.userId(), "expectedVersion", version(unassigned)));
		assertEquals(200, assigned.status(), assigned.rawBody());
		assertEquals("ASSIGNED", assigned.body().path("status").asString());
	}

	/** Q9-3: the other roles get the security 403 on every call, with valid input; nothing is read or changed. */
	@Test
	void list_otherRoles_return403_onEveryOwnerLeadsCall() throws Exception {
		String lead = submit(SON_TRA);

		for (Map.Entry<String, TestUser> entry : otherRoles.entrySet()) {
			TestUser caller = entry.getValue();
			assertSecurityBody(api.get(caller, LEADS), 403);
			assertSecurityBody(api.get(caller, LEADS + "/" + lead), 403);
			assertSecurityBody(api.post(caller, LEADS + "/" + lead + "/assign",
					Map.of("assigneeUserId", sale2.userId(), "expectedVersion", 0)), 403);
			assertSecurityBody(api.post(caller, LEADS + "/" + lead + "/status-changes",
					Map.of("toStatus", "CONTACTED", "expectedVersion", 0)), 403);
			assertSecurityBody(api.post(caller, LEADS + "/" + lead + "/activities", Map.of("note", "Đã gọi")),
					403);
		}

		assertEquals("ASSIGNED", status(lead));
		assertEquals(sale1.userId(), assignee(lead));
		assertEquals(0L, version(lead));
		assertEquals(0, accessLogs(lead));
		assertEquals(2, activityCount(lead));
	}

	/** W9-18: the list is not public. */
	@Test
	void list_withoutToken_returns401() throws Exception {
		assertSecurityBody(api.get(null, LEADS), 401);
	}

	/** Spec 6: 400 VALIDATION_FAILED on the query parameter that is wrong. */
	@Test
	void list_badSizePageScopeStatus_return400OnThatParameter() throws Exception {
		assertValidationError(api.get(saleLeader, LEADS + "?size=0"), "size");
		assertValidationError(api.get(saleLeader, LEADS + "?size=101"), "size");
		assertValidationError(api.get(saleLeader, LEADS + "?page=-1"), "page");
		assertValidationError(api.get(saleLeader, LEADS + "?scope=x"), "scope");
		assertValidationError(api.get(saleLeader, LEADS + "?status=NOPE"), "status");
	}

	/** acquisition-owner-lead-queue C-15: list items carry the contact name and ward, never contact data. */
	@Test
	void list_summary_hasNoPhoneEmailAddressOrCoordinates() throws Exception {
		String phone = nextPhone();
		String address = PHONE_SEQUENCE.get() + " Võ Nguyên Giáp, căn B-0907";
		String lead = submit(SON_TRA, phone, address);

		Result result = okList(sale1, "?size=100");

		JsonNode item = item(result, lead);
		assertEquals(SUMMARY_FIELDS, fieldNames(item));
		assertEquals("Nguyễn Thị Lan", item.path("contactName").asString());
		assertEquals(SON_TRA, item.path("wardCode").asString());
		assertEquals("Sơn Trà", item.path("wardName").asString());
		String raw = result.rawBody();
		for (String hidden : List.of(phone.replace(" ", ""), phone.replace(" ", "").substring(1), "lan@example.com",
				"Võ Nguyên Giáp", "16.0678", "108.2208")) {
			assertFalse(raw.contains(hidden), "the list holds " + hidden);
		}
	}

	/** Spec 6: newest first, then id; page, size and totalElements describe the whole filtered list. */
	@Test
	void list_pagingAndOrder_newestFirst() throws Exception {
		String query = "?scope=all&wardCode=" + HOA_KHANH;
		long before = okList(saleLeader, query + "&size=1").body().path("totalElements").asLong();
		String first = submit(HOA_KHANH);
		String second = submit(HOA_KHANH);
		String third = submit(HOA_KHANH);

		Result page0 = okList(saleLeader, query + "&size=2&page=0");
		Result page1 = okList(saleLeader, query + "&size=2&page=1");

		assertEquals(List.of("items", "page", "size", "totalElements"), fieldNames(page0.body()));
		assertEquals(List.of(third, second), ids(page0));
		assertEquals(0, page0.body().path("page").asInt());
		assertEquals(2, page0.body().path("size").asInt());
		assertEquals(before + 3, page0.body().path("totalElements").asLong());
		assertEquals(first, ids(page1).get(0));
		assertEquals(1, page1.body().path("page").asInt());
		Instant newest = Instant.parse(page0.body().path("items").get(0).path("createdAt").asString());
		Instant next = Instant.parse(page0.body().path("items").get(1).path("createdAt").asString());
		assertFalse(newest.isBefore(next));
	}

	/**
	 * acquisition-owner-lead-queue-ui DS-1, DS-2: the lead whose call-back is overdue stands before the newer ones, for
	 * its assignee and in the whole queue. Its time is older than that of any other lead of this class.
	 */
	@Test
	void list_mineAndAll_overdueLeadFirst() throws Exception {
		String overdue = submit(SON_TRA);
		String newer = submit(SON_TRA);
		assertEquals(201, api.post(sale1, LEADS + "/" + overdue + "/activities",
				Map.of("note", "Hẹn gọi lại", "nextActionAt", "2020-01-01T02:00:00Z")).status());

		Result mine = okList(sale1, "?scope=mine&size=100");
		Result all = okList(saleLeader, "?scope=all&size=100");

		for (Result page : List.of(mine, all)) {
			assertEquals(overdue, ids(page).get(0));
			assertTrue(ids(page).indexOf(newer) > 0, "the newer lead is after it");
			assertEquals(ids(page).size(), Set.copyOf(ids(page)).size());
		}
	}

	/**
	 * SV-104 ACQ-05: a page whose first row is past the largest offset the database query takes is a page past the end
	 * like any other: no items, and the size of the whole list. The page number that still fits answers the same.
	 */
	@Test
	void list_pagePastTheLargestOffset_returnsNoItemsAndTheTotal() throws Exception {
		String query = "?scope=all&wardCode=" + HOA_KHANH;
		submit(HOA_KHANH);
		long total = okList(saleLeader, query + "&size=1").body().path("totalElements").asLong();

		for (String paging : List.of("&size=100&page=21474836", "&size=100&page=21474837", "&size=2&page=2147483647")) {
			Result result = okList(saleLeader, query + paging);

			assertEquals(List.of(), ids(result), paging);
			assertEquals(total, result.body().path("totalElements").asLong(), paging);
			assertTrue(paging.endsWith("page=" + result.body().path("page").asInt()), result.rawBody());
		}
	}

	// ==================== Q9-11: detail and access log ====================

	/** Q9-11: every detail GET writes one access-log row; the list writes none; the detail holds no hash. */
	@Test
	void detail_forAssignedSale_returnsFullDetailAndWritesAccessLogRow() throws Exception {
		String phone = nextPhone();
		String lead = submit(SON_TRA, phone, PHONE_SEQUENCE.get() + " Trần Hưng Đạo");
		okList(sale1, "?size=100");
		okList(saleLeader, "?scope=all&size=100");
		assertEquals(0, accessLogs(lead));

		Result result = api.get(sale1, LEADS + "/" + lead);

		assertEquals(200, result.status(), result.rawBody());
		List<Map<String, Object>> logs = jdbc.queryForList(
				"select user_id, accessed_at from owner_lead_access_logs where lead_id = ?", lead);
		assertEquals(1, logs.size());
		assertEquals(sale1.userId(), logs.get(0).get("user_id"));
		Instant accessedAt = ((Timestamp) logs.get(0).get("accessed_at")).toInstant();
		assertTrue(accessedAt.isAfter(Instant.now().minus(5, ChronoUnit.MINUTES)), accessedAt.toString());
		assertEquals(200, api.get(sale1, LEADS + "/" + lead).status());
		assertEquals(2, accessLogs(lead));

		JsonNode detail = result.body();
		assertEquals(lead, detail.path("id").asString());
		assertEquals("ASSIGNED", detail.path("status").asString());
		assertEquals(sale1.userId(), detail.path("assignedUserId").asString());
		assertEquals("+84" + phone.replace(" ", "").substring(1), detail.path("phone").asString());
		assertEquals("lan@example.com", detail.path("email").asString());
		assertEquals(0, detail.path("latitude").decimalValue().compareTo(new java.math.BigDecimal("16.0678")));
		assertEquals(15_000_000L, detail.path("askingPrice").path("amount").asLong());
		assertEquals("VND", detail.path("askingPrice").path("currency").asString());
		assertEquals("MONTH", detail.path("askingPrice").path("unit").asString());
		assertEquals("WEB", detail.path("source").asString());
		assertTrue(detail.path("duplicateOfLeadId").isNull());
		assertTrue(detail.path("closeReason").isNull());
		assertEquals(0, detail.path("duplicateCandidates").size());
		assertEquals(List.of("noticeVersion", "acceptedAt"), fieldNames(detail.path("consent")));
		assertEquals("owner-intake-2026-10-21", detail.path("consent").path("noticeVersion").asString());
		// acquisition-owner-lead-queue-ui 4.1: lastActivityAt is a list field, the detail does not carry it
		List<String> detailSummaryFields = SUMMARY_FIELDS.stream().filter(name -> !name.equals("lastActivityAt"))
				.toList();
		assertTrue(fieldNames(detail).containsAll(detailSummaryFields), fieldNames(detail).toString());
		assertFalse(fieldNames(detail).contains("lastActivityAt"));
		assertTrue(fieldNames(detail).containsAll(List.of("phone", "email", "addressDetail", "latitude", "longitude",
				"askingPrice", "availableFrom", "notes", "preferredCallbackTime", "source", "duplicateOfLeadId",
				"closeReason", "consent", "duplicateCandidates", "intentChangesTotal")), fieldNames(detail).toString());
		assertFalse(fieldNames(detail).contains("activities"), "the History has a read of its own (SV-055)");
		String raw = result.rawBody().toLowerCase(java.util.Locale.ROOT);
		assertFalse(raw.contains("snapshot") || raw.contains("hash"), result.rawBody());

		JsonNode activities = api.history(sale1, lead);
		assertEquals(List.of("SUBMITTED", "AUTO_ASSIGNED"), types(activities));
		assertTrue(activities.get(0).path("actorUserId").isNull());
		assertEquals(sale1.userId(), activities.get(1).path("toAssigneeId").asString());
		assertFalse(Instant.parse(activities.get(1).path("occurredAt").asString())
				.isBefore(Instant.parse(activities.get(0).path("occurredAt").asString())));
	}

	/**
	 * Every value of the detail and its exact keys, on a lead with every optional field. No lead has a close reason and a
	 * call-back time through the API, so those columns are set here.
	 */
	@Test
	void detail_leadWithEveryOptionalField_answersEachValueUnderItsOwnName() throws Exception {
		String phone = nextPhone();
		String original = submit(SON_TRA, phone, "1 Ngô Quyền");
		String lead = submit(SON_TRA, phone, "2 Ngô Quyền");
		assertEquals(1, jdbc.update("""
				update owner_leads set created_at = timestamptz '2026-10-30 02:03:04Z',
				    next_action_at = timestamptz '2026-11-20 03:00:00Z', close_reason = 'Chủ nhà đổi ý',
				    duplicate_of_lead_id = ?, version = 7 where id = ?""", original, lead));

		Map<String, Object> expected = new LinkedHashMap<>();
		expected.put("id", lead);
		expected.put("requestCode", requestCode(lead));
		expected.put("status", "ASSIGNED");
		expected.put("intent", "LONG_TERM_RENT");
		expected.put("contactName", "Nguyễn Thị Lan");
		expected.put("provinceCode", "48");
		expected.put("wardCode", SON_TRA);
		expected.put("wardName", "Sơn Trà");
		expected.put("propertyType", "APARTMENT");
		expected.put("assignedUserId", sale1.userId());
		expected.put("assignedUserName", "W9 SALE");
		expected.put("nextActionAt", "2026-11-20T03:00:00Z");
		expected.put("possibleDuplicate", true);
		expected.put("createdAt", "2026-10-30T02:03:04Z");
		expected.put("version", 7);
		expected.put("phone", "+84" + phone.replace(" ", "").substring(1));
		expected.put("email", "lan@example.com");
		expected.put("addressDetail", "2 Ngô Quyền");
		expected.put("latitude", 16.0678);
		expected.put("longitude", 108.2208);
		expected.put("askingPrice", AcquisitionApiTestSupport.price(15_000_000, "MONTH"));
		expected.put("availableFrom", "2026-11-01");
		expected.put("notes", "Có nội thất");
		expected.put("preferredCallbackTime", "Buổi tối");
		expected.put("source", "WEB");
		expected.put("duplicateOfLeadId", original);
		expected.put("closeReason", "Chủ nhà đổi ý");
		expected.put("consent", Map.of("noticeVersion", "owner-intake-2026-10-21", "acceptedAt",
				instant("select accepted_at from consent_records where id = "
						+ "(select consent_record_id from owner_leads where id = ?)", lead)));
		expected.put("duplicateCandidates", List.of(Map.of("id", original, "requestCode", requestCode(original),
				"status", "ASSIGNED", "createdAt", instant("select created_at from owner_leads where id = ?", original))));
		expected.put("intentChanges", List.of());
		expected.put("intentChangesTotal", 0);

		assertEquals(api.json().readTree(api.json().writeValueAsString(expected)), okDetail(sale1, lead));
	}

	/** SV-055: the answer does not grow with the History of the lead. */
	@Test
	void detail_afterFiveHundredNotes_isTheSameAnswer() throws Exception {
		String lead = submit(SON_TRA);
		Result before = api.get(sale1, LEADS + "/" + lead);
		assertEquals(200, before.status(), before.rawBody());
		assertEquals(500, jdbc.update("""
				insert into owner_lead_activities (id, lead_id, type, actor_user_id, note, occurred_at)
				select 5000000 + n, ?, 'NOTE_ADDED', ?, 'note ' || n, timestamptz '2026-10-30 02:00:00Z' + n * interval '1 second'
				from generate_series(1, 500) n""", lead, sale1.userId()));

		Result after = api.get(sale1, LEADS + "/" + lead);

		assertEquals(before.rawBody().length(), after.rawBody().length());
		assertEquals(before.rawBody(), after.rawBody());
	}

	private String instant(String sql, String leadId) {
		return jdbc.queryForObject(sql, Timestamp.class, leadId).toInstant().toString();
	}

	/**
	 * Q9-4: a SALE asking for another person's lead gets exactly the answer of an id that does not exist (status and
	 * body, but the correlation id), on detail, status change and note; the hidden attempt is not access-logged.
	 */
	@Test
	void detail_statusChange_activities_onAnotherSalesLead_return404WithTheMissingIdBody() throws Exception {
		String hidden = submit(SON_TRA);
		String missing = ulidGenerator.generateId();
		Map<String, Object> statusChange = Map.of("toStatus", "CONTACTED", "expectedVersion", 0);
		Map<String, Object> note = Map.of("note", "Đã gọi");

		List<Result[]> pairs = List.of(
				new Result[] { api.get(sale2, LEADS + "/" + hidden), api.get(sale2, LEADS + "/" + missing) },
				new Result[] { api.post(sale2, LEADS + "/" + hidden + "/status-changes", statusChange),
						api.post(sale2, LEADS + "/" + missing + "/status-changes", statusChange) },
				new Result[] { api.post(sale2, LEADS + "/" + hidden + "/activities", note),
						api.post(sale2, LEADS + "/" + missing + "/activities", note) });

		for (Result[] pair : pairs) {
			Result onHidden = pair[0];
			Result onMissing = pair[1];
			assertEquals(404, onHidden.status(), onHidden.rawBody());
			assertEquals(onMissing.status(), onHidden.status());
			assertEquals("NOT_FOUND", onHidden.body().path("code").asString());
			assertEquals(0, onHidden.body().path("errors").size());
			assertEquals(withoutCorrelationId(onMissing.body()), withoutCorrelationId(onHidden.body()));
			assertFalse(onHidden.rawBody().contains(hidden), "the hidden id is never echoed");
		}
		assertEquals(0, accessLogs(hidden));
		assertEquals(0, count("select count(*) from owner_lead_access_logs where user_id = ? and lead_id = ?",
				sale2.userId(), hidden));
		assertEquals("ASSIGNED", status(hidden));
		assertEquals(0L, version(hidden));
		assertEquals(2, activityCount(hidden));
	}

	// ==================== Q9-17: duplicates the viewer can see ====================

	/**
	 * Q9-17: candidates and the lead a duplicate repeats are shown only when the viewer can see them; closing as a
	 * duplicate of a hidden, a duplicate, the same or an unknown lead is one and the same 400.
	 */
	@Test
	void candidates_saleSeesOnlyVisibleOnes() throws Exception {
		String phone = nextPhone();
		String a = submit(SON_TRA, phone, PHONE_SEQUENCE.get() + " Hoàng Sa, căn 1");
		String b = submit(NGU_HANH_SON, phone, PHONE_SEQUENCE.get() + " Hoàng Sa, căn 2");
		assertEquals(sale2.userId(), assignee(b));

		JsonNode aForSale1 = okDetail(sale1, a);
		assertFalse(aForSale1.path("possibleDuplicate").asBoolean());
		assertEquals(0, aForSale1.path("duplicateCandidates").size());
		assertFalse(item(okList(sale1, "?size=100"), a).path("possibleDuplicate").asBoolean());
		JsonNode bForSale2 = okDetail(sale2, b);
		assertFalse(bForSale2.path("possibleDuplicate").asBoolean());
		assertEquals(0, bForSale2.path("duplicateCandidates").size());

		JsonNode aForLeader = okDetail(saleLeader, a);
		assertTrue(aForLeader.path("possibleDuplicate").asBoolean());
		assertEquals(List.of(b), candidateIds(aForLeader));
		assertEquals(List.of("id", "requestCode", "status", "createdAt"),
				fieldNames(aForLeader.path("duplicateCandidates").get(0)));
		assertEquals(List.of(a), candidateIds(okDetail(saleLeader, b)));
		assertTrue(item(okList(saleLeader, "?scope=all&size=100&wardCode=" + SON_TRA), a)
				.path("possibleDuplicate").asBoolean());

		Result closedB = api.post(saleLeader, LEADS + "/" + b + "/status-changes", Map.of("toStatus", "DUPLICATE",
				"expectedVersion", version(b), "reason", "Cùng chủ nhà", "duplicateOfLeadId", a));
		assertEquals(200, closedB.status(), closedB.rawBody());
		assertTrue(okDetail(sale2, b).path("duplicateOfLeadId").isNull());
		assertEquals(a, okDetail(saleLeader, b).path("duplicateOfLeadId").asString());

		String hiddenOpen = submit(NGU_HANH_SON);
		String ownDuplicate = submit(SON_TRA);
		Result closedOwn = api.post(sale1, LEADS + "/" + ownDuplicate + "/status-changes", Map.of("toStatus",
				"DUPLICATE", "expectedVersion", version(ownDuplicate), "reason", "Gửi hai lần", "duplicateOfLeadId", a));
		assertEquals(200, closedOwn.status(), closedOwn.rawBody());

		Set<String> messages = new HashSet<>();
		for (String target : List.of(hiddenOpen, ownDuplicate, a, ulidGenerator.generateId(), "not-a-lead-id")) {
			Result result = api.post(sale1, LEADS + "/" + a + "/status-changes", Map.of("toStatus", "DUPLICATE",
					"expectedVersion", version(a), "reason", "Trùng", "duplicateOfLeadId", target));
			assertValidationError(result, "duplicateOfLeadId");
			assertFalse(result.rawBody().contains(target), "the target id is never echoed");
			messages.add(result.body().path("errors").get(0).path("message").asString());
		}
		assertEquals(1, messages.size(), messages.toString());
		assertEquals("ASSIGNED", status(a));
	}

	// ==================== Q9-5, Q9-6: assignment ====================

	/**
	 * Q9-5, Q9-6: a NEW lead becomes ASSIGNED with one ASSIGNED activity; reassigning removes the old person's
	 * access at once (detail, list, status change and note) while the new one sees the next action and the notes.
	 */
	@Test
	void assign_leader_newLeadBecomesAssigned_andReassignRevokesTheOldPerson() throws Exception {
		String lead = submit(AN_HAI);
		JsonNode fresh = okDetail(saleLeader, lead);
		assertEquals("NEW", fresh.path("status").asString());
		assertTrue(fresh.path("assignedUserId").isNull());
		long v0 = fresh.path("version").asLong();

		Result assigned = api.post(saleLeader, LEADS + "/" + lead + "/assign",
				Map.of("assigneeUserId", sale1.userId(), "expectedVersion", v0));
		assertEquals(200, assigned.status(), assigned.rawBody());
		assertEquals(SUMMARY_FIELDS, fieldNames(assigned.body()));
		assertEquals("ASSIGNED", assigned.body().path("status").asString());
		assertEquals(sale1.userId(), assigned.body().path("assignedUserId").asString());
		assertEquals(v0 + 1, assigned.body().path("version").asLong());
		JsonNode history = api.history(saleLeader, lead);
		assertEquals(List.of("SUBMITTED", "ASSIGNED"), types(history));
		JsonNode assignment = history.get(1);
		assertEquals("NEW", assignment.path("fromStatus").asString());
		assertEquals("ASSIGNED", assignment.path("toStatus").asString());
		assertTrue(assignment.path("fromAssigneeId").isNull());
		assertEquals(sale1.userId(), assignment.path("toAssigneeId").asString());
		assertEquals(saleLeader.userId(), assignment.path("actorUserId").asString());

		Result planned = api.post(sale1, LEADS + "/" + lead + "/activities",
				Map.of("note", "Hẹn gọi lại", "nextActionAt", NEXT_ACTION.toString()));
		assertEquals(201, planned.status(), planned.rawBody());
		Result plain = api.post(sale1, LEADS + "/" + lead + "/activities", Map.of("note", "Chủ nhà đi vắng"));
		assertEquals(201, plain.status(), plain.rawBody());
		long beforeReassign = plain.body().path("lead").path("version").asLong();
		assertEquals(v0 + 2, beforeReassign);

		Result reassigned = api.post(salesManager, LEADS + "/" + lead + "/assign",
				Map.of("assigneeUserId", sale2.userId(), "expectedVersion", beforeReassign));
		assertEquals(200, reassigned.status(), reassigned.rawBody());
		assertEquals(sale2.userId(), reassigned.body().path("assignedUserId").asString());
		assertEquals("ASSIGNED", reassigned.body().path("status").asString());
		assertEquals(beforeReassign + 1, reassigned.body().path("version").asLong());

		assertEquals(404, api.get(sale1, LEADS + "/" + lead).status());
		assertFalse(ids(okList(sale1, "?size=100")).contains(lead));
		assertEquals(404, api.post(sale1, LEADS + "/" + lead + "/status-changes",
				Map.of("toStatus", "CONTACTED", "expectedVersion", beforeReassign + 1)).status());
		assertEquals(404, api.post(sale1, LEADS + "/" + lead + "/activities", Map.of("note", "Còn tôi")).status());

		JsonNode forSale2 = okDetail(sale2, lead);
		assertEquals(NEXT_ACTION, Instant.parse(forSale2.path("nextActionAt").asString()));
		JsonNode activities = api.history(sale2, lead);
		assertEquals(List.of("SUBMITTED", "ASSIGNED", "NOTE_ADDED", "NOTE_ADDED", "REASSIGNED"), types(activities));
		assertEquals("Hẹn gọi lại", activities.get(2).path("note").asString());
		assertEquals("Chủ nhà đi vắng", activities.get(3).path("note").asString());
		JsonNode reassignment = activities.get(4);
		assertEquals(sale1.userId(), reassignment.path("fromAssigneeId").asString());
		assertEquals(sale2.userId(), reassignment.path("toAssigneeId").asString());
		assertEquals(salesManager.userId(), reassignment.path("actorUserId").asString());
		assertTrue(ids(okList(sale2, "?size=100")).contains(lead));
	}

	/**
	 * Q9-6, acquisition-owner-lead-queue E-4: a user without SALE or SALE_LEADER, a locked one or an unknown id is a
	 * 422; the lead stays.
	 */
	@Test
	void assign_toUserWithoutSaleRoleOrLocked_returns422OnAssigneeUserId() throws Exception {
		String lead = submit(AN_HAI);
		long version = version(lead);

		for (String userId : List.of(customer.userId(), lockedSale.userId(), roleless.userId(),
				ulidGenerator.generateId())) {
			Result result = api.post(saleLeader, LEADS + "/" + lead + "/assign",
					Map.of("assigneeUserId", userId, "expectedVersion", version));

			assertEquals(422, result.status(), result.rawBody());
			assertEquals("INELIGIBLE_ASSIGNEE", result.body().path("code").asString());
			assertEquals(1, result.body().path("errors").size());
			assertEquals("assigneeUserId", result.body().path("errors").get(0).path("field").asString());
			assertFalse(result.rawBody().contains(userId), "the id is never echoed");
		}
		assertEquals("NEW", status(lead));
		assertEquals(version, version(lead));
		assertEquals(1, activityCount(lead));
	}

	/** Q9-6: a closed lead cannot be assigned: 409 on status with no allowed status. */
	@Test
	void assign_closedLead_returns409StatusWithEmptyAllowed() throws Exception {
		String lead = submit(AN_HAI);
		Result closed = api.post(saleLeader, LEADS + "/" + lead + "/status-changes",
				Map.of("toStatus", "REJECTED", "expectedVersion", version(lead), "reason", "Không phải chủ nhà"));
		assertEquals(200, closed.status(), closed.rawBody());
		long version = closed.body().path("version").asLong();

		Result result = api.post(saleLeader, LEADS + "/" + lead + "/assign",
				Map.of("assigneeUserId", sale1.userId(), "expectedVersion", version));

		assertTransitionError(result, "status", Set.of());
		assertEquals("REJECTED", status(lead));
		assertEquals(version, version(lead));
	}

	/** Q9-6: a SALE cannot hand out leads, not even their own. */
	@Test
	void assign_asSale_returns403() throws Exception {
		String lead = submit(SON_TRA);

		assertSecurityBody(api.post(sale1, LEADS + "/" + lead + "/assign",
				Map.of("assigneeUserId", sale2.userId(), "expectedVersion", 0)), 403);

		assertEquals(sale1.userId(), assignee(lead));
		assertEquals(0L, version(lead));
	}

	/** Spec 6: assigning the current assignee changes nothing: 200, same version, no activity. */
	@Test
	void assign_sameAssignee_returns200AndVersionUnchanged() throws Exception {
		String lead = submit(SON_TRA);
		long version = version(lead);

		Result result = api.post(admin, LEADS + "/" + lead + "/assign",
				Map.of("assigneeUserId", sale1.userId(), "expectedVersion", version));

		assertEquals(200, result.status(), result.rawBody());
		assertEquals(version, result.body().path("version").asLong());
		assertEquals(sale1.userId(), result.body().path("assignedUserId").asString());
		assertEquals(version, version(lead));
		assertEquals(2, activityCount(lead));
	}

	/** Q9-10, acquisition-owner-lead-queue BR-9: a version that is not the current one is refused; nothing changes. */
	@Test
	void assign_staleExpectedVersion_returns409ConcurrentModification() throws Exception {
		String lead = submit(AN_HAI);
		long version = version(lead);

		Result result = api.post(saleLeader, LEADS + "/" + lead + "/assign",
				Map.of("assigneeUserId", sale1.userId(), "expectedVersion", version + 5));

		assertEquals(409, result.status(), result.rawBody());
		assertEquals("CONCURRENT_MODIFICATION", result.body().path("code").asString());
		assertEquals(List.of("expectedVersion"), errorFields(result));
		assertEquals("NEW", status(lead));
		assertEquals(version, version(lead));
	}

	@Test
	void assign_invalidBody_returns400OnAssigneeUserIdOrExpectedVersion() throws Exception {
		String lead = submit(AN_HAI);
		String path = LEADS + "/" + lead + "/assign";

		assertValidationError(api.post(saleLeader, path, Map.of("expectedVersion", 0)), "assigneeUserId");
		assertValidationError(api.post(saleLeader, path, Map.of("assigneeUserId", "  ", "expectedVersion", 0)),
				"assigneeUserId");
		assertValidationError(api.post(saleLeader, path, Map.of("assigneeUserId", sale1.userId())),
				"expectedVersion");
		assertValidationError(api.post(saleLeader, path,
				Map.of("assigneeUserId", sale1.userId(), "expectedVersion", -1)), "expectedVersion");
		assertEquals("NEW", status(lead));
	}

	/** User ids are ULIDs of 26 characters (users.id): a huge one is refused on the field before any lookup. */
	@Test
	void assign_assigneeUserIdOf1Mb_returns400OnAssigneeUserId() throws Exception {
		String lead = submit(AN_HAI);

		Result result = api.post(saleLeader, LEADS + "/" + lead + "/assign",
				Map.of("assigneeUserId", "x".repeat(1_000_000), "expectedVersion", 0));

		assertValidationError(result, "assigneeUserId");
		assertFalse(result.rawBody().contains("xxxxxxxxxx"), "the value is not echoed");
		assertEquals("NEW", status(lead));
	}

	@Test
	void list_wardCodeOver10Chars_returns400OnWardCode() throws Exception {
		assertEquals(200, api.get(saleLeader, LEADS + "?scope=all&wardCode=1234567890").status());
		assertValidationError(api.get(saleLeader, LEADS + "?scope=all&wardCode=12345678901"), "wardCode");
	}

	/** expectedVersion is never negative, as on the assign endpoint. */
	@Test
	void statusChange_negativeExpectedVersion_returns400OnExpectedVersion() throws Exception {
		String lead = submit(SON_TRA);

		assertValidationError(api.post(sale1, LEADS + "/" + lead + "/status-changes",
				Map.of("toStatus", "CONTACTED", "expectedVersion", -1)), "expectedVersion");
		assertEquals("ASSIGNED", status(lead));
	}

	/** A request enum is a string code: a JSON number or a numeric string gets the 400 of an unknown code. */
	@Test
	void statusChange_toStatusAsNumberOrNumericString_returnsTheSame400AsAnUnknownCode() throws Exception {
		String lead = submit(SON_TRA);
		String path = LEADS + "/" + lead + "/status-changes";

		Result unknown = api.post(sale1, path, Map.of("toStatus", "NOPE", "expectedVersion", 0));
		assertValidationError(unknown, "toStatus");
		for (Object value : List.of(1, "1")) {
			Result result = api.post(sale1, path, Map.of("toStatus", value, "expectedVersion", 0));

			assertValidationError(result, "toStatus");
			assertEquals(withoutCorrelationId(unknown.body()), withoutCorrelationId(result.body()));
		}
		assertEquals("ASSIGNED", status(lead));
		assertEquals(0L, version(lead));
	}

	/**
	 * A next action time outside what the database can store (before 1970 or from year 10000 on) is a 400 on
	 * nextActionAt on both endpoints that take it, never a 500.
	 */
	@Test
	void statusChangeAndNote_nextActionAtOutOfStorableRange_return400OnNextActionAt() throws Exception {
		String lead = submit(SON_TRA);

		for (String value : List.of("+1000000-01-01T00:00:00Z", "+10000-01-01T00:00:00Z", "1969-12-31T23:59:59Z")) {
			assertValidationError(api.post(sale1, LEADS + "/" + lead + "/status-changes",
					Map.of("toStatus", "CONTACTED", "expectedVersion", 0, "nextActionAt", value)), "nextActionAt");
			assertValidationError(api.post(sale1, LEADS + "/" + lead + "/activities",
					Map.of("note", "Hẹn khảo sát", "nextActionAt", value)), "nextActionAt");
		}

		assertEquals("ASSIGNED", status(lead));
		assertEquals(0L, version(lead));
		assertEquals(2, activityCount(lead));
	}

	/**
	 * acquisition-owner-lead-queue C-17: an over-long duplicate target gets exactly the field and message of an unknown
	 * one, so the length rule tells nothing either.
	 */
	@Test
	void statusChange_duplicateOfLeadIdOf1Mb_returnsTheSame400AsAnUnknownTarget() throws Exception {
		String lead = submit(SON_TRA);
		String path = LEADS + "/" + lead + "/status-changes";

		Result unknown = api.post(sale1, path, Map.of("toStatus", "DUPLICATE", "expectedVersion", 0, "reason", "Trùng",
				"duplicateOfLeadId", "01JZZZZZZZZZZZZZZZZZZZZZZZ"));
		Result huge = api.post(sale1, path, Map.of("toStatus", "DUPLICATE", "expectedVersion", 0, "reason", "Trùng",
				"duplicateOfLeadId", "x".repeat(1_000_000)));

		assertValidationError(unknown, "duplicateOfLeadId");
		assertValidationError(huge, "duplicateOfLeadId");
		assertEquals(withoutCorrelationId(unknown.body()), withoutCorrelationId(huge.body()));
		assertEquals("ASSIGNED", status(lead));
	}

	// ==================== Q9-7, Q9-8: status changes ====================

	/** Q9-7: ASSIGNED -> CONTACTED -> ON_HOLD -> CONTACTED, each with the new version and a STATUS_CHANGED entry. */
	@Test
	void statusChange_allowedTransitions_succeedWithActivities() throws Exception {
		String lead = submit(SON_TRA);
		long version = version(lead);

		for (String to : List.of("CONTACTED", "ON_HOLD", "CONTACTED")) {
			Result result = api.post(sale1, LEADS + "/" + lead + "/status-changes",
					Map.of("toStatus", to, "expectedVersion", version));

			assertEquals(200, result.status(), result.rawBody());
			assertEquals(SUMMARY_FIELDS, fieldNames(result.body()));
			assertEquals(to, result.body().path("status").asString());
			assertEquals(version + 1, result.body().path("version").asLong());
			version = result.body().path("version").asLong();
		}

		JsonNode activities = api.history(sale1, lead);
		assertEquals(List.of("SUBMITTED", "AUTO_ASSIGNED", "STATUS_CHANGED", "STATUS_CHANGED", "STATUS_CHANGED"),
				types(activities));
		List<String> moves = new ArrayList<>();
		for (int i = 2; i < 5; i++) {
			JsonNode activity = activities.get(i);
			moves.add(activity.path("fromStatus").asString() + ">" + activity.path("toStatus").asString());
			assertEquals(sale1.userId(), activity.path("actorUserId").asString());
		}
		assertEquals(List.of("ASSIGNED>CONTACTED", "CONTACTED>ON_HOLD", "ON_HOLD>CONTACTED"), moves);
	}

	/**
	 * Q9-7: a move outside acquisition module brief BR-3 is 409 on toStatus listing exactly the statuses allowed now.
	 */
	@Test
	void statusChange_forbiddenPairs_return409WithAllowedValues() throws Exception {
		String assigned = submit(SON_TRA);
		String fresh = submit(AN_HAI);

		assertTransitionError(api.post(sale1, LEADS + "/" + assigned + "/status-changes",
				Map.of("toStatus", "NEW", "expectedVersion", 0)), "toStatus", OPEN_MOVES_OF_ASSIGNED);
		assertTransitionError(api.post(sale1, LEADS + "/" + assigned + "/status-changes",
				Map.of("toStatus", "QUALIFIED", "expectedVersion", 0)), "toStatus", OPEN_MOVES_OF_ASSIGNED);
		long freshVersion = version(fresh);
		assertTransitionError(api.post(saleLeader, LEADS + "/" + fresh + "/status-changes",
				Map.of("toStatus", "CONTACTED", "expectedVersion", freshVersion)), "toStatus", CLOSING);
		assertTransitionError(api.post(saleLeader, LEADS + "/" + fresh + "/status-changes",
				Map.of("toStatus", "ASSIGNED", "expectedVersion", freshVersion)), "toStatus", CLOSING);

		assertEquals("ASSIGNED", status(assigned));
		assertEquals(0L, version(assigned));
		assertEquals("NEW", status(fresh));
		assertEquals(freshVersion, version(fresh));
	}

	/**
	 * Q9-7, acquisition-owner-lead-queue E-2: a closed lead refuses every status change (nothing allowed) and every
	 * note (field status).
	 */
	@Test
	void statusChange_closedLead_rejectsEveryChangeAndNote() throws Exception {
		String lead = submit(SON_TRA);
		String other = submit(SON_TRA);
		Result closed = api.post(sale1, LEADS + "/" + lead + "/status-changes",
				Map.of("toStatus", "WITHDRAWN", "expectedVersion", 0, "reason", "Chủ nhà rút lại"));
		assertEquals(200, closed.status(), closed.rawBody());
		long version = closed.body().path("version").asLong();
		int activities = activityCount(lead);

		for (String to : List.of("NEW", "ASSIGNED", "CONTACTED", "ON_HOLD", "QUALIFIED", "REJECTED", "WITHDRAWN",
				"DUPLICATE")) {
			Map<String, Object> body = new LinkedHashMap<>();
			body.put("toStatus", to);
			body.put("expectedVersion", version);
			body.put("reason", "Thử lại");
			body.put("duplicateOfLeadId", other);
			assertTransitionError(api.post(sale1, LEADS + "/" + lead + "/status-changes", body), "toStatus", Set.of());
		}
		assertTransitionError(api.post(sale1, LEADS + "/" + lead + "/activities", Map.of("note", "Gọi lại")),
				"status", Set.of());
		assertTransitionError(api.post(sale1, LEADS + "/" + lead + "/activities",
				Map.of("note", "Gọi lại", "nextActionAt", NEXT_ACTION.toString())), "status", Set.of());

		assertEquals("WITHDRAWN", status(lead));
		assertEquals(version, version(lead));
		assertEquals(activities, activityCount(lead));
	}

	/**
	 * Q9-8, acquisition-owner-lead-queue E-3: closing needs a reason of 1..500 characters, DUPLICATE also the lead it
	 * repeats; closing clears the next action.
	 */
	@Test
	void statusChange_closing_requiresReasonAndDuplicateOf() throws Exception {
		String lead = submit(SON_TRA);
		Result planned = api.post(sale1, LEADS + "/" + lead + "/activities",
				Map.of("note", "Hẹn khảo sát", "nextActionAt", NEXT_ACTION.toString()));
		assertEquals(201, planned.status(), planned.rawBody());
		long version = planned.body().path("lead").path("version").asLong();
		String path = LEADS + "/" + lead + "/status-changes";

		assertValidationError(api.post(sale1, path, Map.of("toStatus", "REJECTED", "expectedVersion", version)),
				"reason");
		assertValidationError(api.post(sale1, path,
				Map.of("toStatus", "REJECTED", "expectedVersion", version, "reason", "   ")), "reason");
		assertValidationError(api.post(sale1, path,
				Map.of("toStatus", "REJECTED", "expectedVersion", version, "reason", "a".repeat(501))), "reason");
		assertValidationError(api.post(sale1, path,
				Map.of("toStatus", "DUPLICATE", "expectedVersion", version, "reason", "Trùng")), "duplicateOfLeadId");
		assertValidationError(api.post(sale1, path, Map.of("toStatus", "DUPLICATE", "expectedVersion", version,
				"reason", "Trùng", "duplicateOfLeadId", "")), "duplicateOfLeadId");
		assertEquals("ASSIGNED", status(lead));
		assertEquals(version, version(lead));

		Result result = api.post(sale1, path, Map.of("toStatus", "REJECTED", "expectedVersion", version,
				"reason", "  Chủ nhà không muốn cho thuê  "));

		assertEquals(200, result.status(), result.rawBody());
		assertEquals("REJECTED", result.body().path("status").asString());
		assertTrue(result.body().path("nextActionAt").isNull());
		Map<String, Object> row = jdbc.queryForMap("select close_reason, next_action_at from owner_leads where id = ?",
				lead);
		assertEquals("Chủ nhà không muốn cho thuê", row.get("close_reason"));
		assertEquals(null, row.get("next_action_at"));
		JsonNode detail = okDetail(sale1, lead);
		assertEquals("Chủ nhà không muốn cho thuê", detail.path("closeReason").asString());
		JsonNode history = api.history(sale1, lead);
		JsonNode last = history.get(history.size() - 1);
		assertEquals("STATUS_CHANGED", last.path("type").asString());
		assertEquals("REJECTED", last.path("toStatus").asString());
		assertTrue(last.path("nextActionAt").isNull());
	}

	/**
	 * acquisition-owner-lead-queue BR-2, spec 5.3: a DUPLICATE close of another person's lead, with a target the caller
	 * sees, gets exactly the answer of an id that does not exist (status and body, but the correlation id).
	 */
	@Test
	void statusChange_duplicateOnAnotherSalesLead_returns404WithTheMissingIdBody() throws Exception {
		String hidden = submit(SON_TRA);
		String own = submit(NGU_HANH_SON);
		String missing = ulidGenerator.generateId();
		Map<String, Object> close = Map.of("toStatus", "DUPLICATE", "expectedVersion", 0, "reason", "Trùng",
				"duplicateOfLeadId", own);

		Result onHidden = api.post(sale2, LEADS + "/" + hidden + "/status-changes", close);
		Result onMissing = api.post(sale2, LEADS + "/" + missing + "/status-changes", close);

		assertEquals(404, onHidden.status(), onHidden.rawBody());
		assertEquals(404, onMissing.status(), onMissing.rawBody());
		assertEquals("NOT_FOUND", onHidden.body().path("code").asString());
		assertEquals(0, onHidden.body().path("errors").size());
		assertEquals(withoutCorrelationId(onMissing.body()), withoutCorrelationId(onHidden.body()));
		assertFalse(onHidden.rawBody().contains(hidden), "the hidden id is never echoed");
		assertEquals("ASSIGNED", status(hidden));
		assertEquals(0L, version(hidden));
	}

	/** acquisition-owner-lead-queue BR-9: a DUPLICATE close on an outdated version is refused; nothing changes. */
	@Test
	void statusChange_duplicateWithStaleExpectedVersion_returns409ConcurrentModification() throws Exception {
		String original = submit(SON_TRA);
		String lead = submit(SON_TRA);
		long version = version(lead);

		Result result = api.post(sale1, LEADS + "/" + lead + "/status-changes", Map.of("toStatus", "DUPLICATE",
				"expectedVersion", version + 5, "reason", "Trùng", "duplicateOfLeadId", original));

		assertEquals(409, result.status(), result.rawBody());
		assertEquals("CONCURRENT_MODIFICATION", result.body().path("code").asString());
		assertEquals(List.of("expectedVersion"), errorFields(result));
		assertEquals("ASSIGNED", status(lead));
		assertEquals(version, version(lead));
	}

	/**
	 * [DEL-8] SV003-D2, DC-12: a forbidden move (toStatus NEW) of a lead that another lead names as its original gets
	 * the body the same move of a lead nobody names gets, DUPLICATE listed in both, so a refusal that changes nothing
	 * tells nothing about duplicates and never names one.
	 */
	@Test
	void statusChange_forbiddenMoveOfAnOriginal_answersLikeAnyLead() throws Exception {
		String original = submit(SON_TRA);
		String plain = submit(SON_TRA);
		String dup = submit(SON_TRA);
		Result closed = api.post(saleLeader, LEADS + "/" + dup + "/status-changes", Map.of("toStatus", "DUPLICATE",
				"expectedVersion", version(dup), "reason", "Trùng", "duplicateOfLeadId", original));
		assertEquals(200, closed.status(), closed.rawBody());
		long originalVersion = version(original);
		long plainVersion = version(plain);
		int originalActivities = activityCount(original);
		int plainActivities = activityCount(plain);

		Result onOriginal = api.post(sale1, LEADS + "/" + original + "/status-changes",
				Map.of("toStatus", "NEW", "expectedVersion", originalVersion));
		Result onPlain = api.post(sale1, LEADS + "/" + plain + "/status-changes",
				Map.of("toStatus", "NEW", "expectedVersion", plainVersion));

		assertTransitionError(onOriginal, "toStatus", OPEN_MOVES_OF_ASSIGNED);
		assertTransitionError(onPlain, "toStatus", OPEN_MOVES_OF_ASSIGNED);
		assertEquals(withoutCorrelationId(onPlain.body()), withoutCorrelationId(onOriginal.body()));
		assertFalse(onOriginal.rawBody().contains(dup), "the duplicate is never named");
		assertEquals("ASSIGNED", status(original));
		assertEquals(originalVersion, version(original));
		assertEquals(originalActivities, activityCount(original));
		assertEquals("ASSIGNED", status(plain));
		assertEquals(plainVersion, version(plain));
		assertEquals(plainActivities, activityCount(plain));
	}

	/**
	 * acquisition-owner-lead-queue C-17 on both ends of the link, [DEL-8] SV003-D1, D2 (DC-1, DC-3): after A is closed
	 * as a duplicate of B, closing B as a duplicate of C is a 409 on toStatus listing B's other statuses, naming no
	 * other lead, and stores no chain; B still takes another duplicate and still closes as REJECTED.
	 */
	@Test
	void statusChange_closingAnOriginalAsDuplicate_returns409AndStoresNoChain() throws Exception {
		String a = submit(SON_TRA);
		String b = submit(SON_TRA);
		String c = submit(SON_TRA);
		String d = submit(SON_TRA);
		Result aToB = api.post(saleLeader, LEADS + "/" + a + "/status-changes", Map.of("toStatus", "DUPLICATE",
				"expectedVersion", version(a), "reason", "Trùng", "duplicateOfLeadId", b));
		assertEquals(200, aToB.status(), aToB.rawBody());
		long versionB = version(b);
		int activitiesB = activityCount(b);

		Result bToC = api.post(saleLeader, LEADS + "/" + b + "/status-changes", Map.of("toStatus", "DUPLICATE",
				"expectedVersion", versionB, "reason", "Trùng", "duplicateOfLeadId", c));

		assertTransitionError(bToC, "toStatus", Set.of("CONTACTED", "ON_HOLD", "REJECTED", "WITHDRAWN"));
		assertFalse(bToC.rawBody().contains(a), "the duplicate is never named");
		assertEquals("ASSIGNED", status(b));
		assertEquals(versionB, version(b));
		assertEquals(activitiesB, activityCount(b));
		assertEquals(null, jdbc.queryForObject("select duplicate_of_lead_id from owner_leads where id = ?",
				String.class, b));

		Result dToB = api.post(saleLeader, LEADS + "/" + d + "/status-changes", Map.of("toStatus", "DUPLICATE",
				"expectedVersion", version(d), "reason", "Trùng", "duplicateOfLeadId", b));
		assertEquals(200, dToB.status(), dToB.rawBody());
		Result rejected = api.post(saleLeader, LEADS + "/" + b + "/status-changes", Map.of("toStatus", "REJECTED",
				"expectedVersion", version(b), "reason", "Không phù hợp"));
		assertEquals(200, rejected.status(), rejected.rawBody());
		assertEquals("REJECTED", status(b));
	}

	/**
	 * [DEL-8] SV003-D3 (DC-4): the SALE who holds B and a leader get the same refusal when they close B as a
	 * duplicate, also when the lead naming B is hidden from the SALE; the body names no other lead (no id, count or
	 * status), only B's own other statuses.
	 */
	@Test
	void statusChange_saleClosingTheOriginalOfAHiddenDuplicate_getsTheSame409AsALeader() throws Exception {
		String b = submit(SON_TRA);
		String c = submit(SON_TRA);
		String hidden = submit(NGU_HANH_SON);
		Result hiddenToB = api.post(saleLeader, LEADS + "/" + hidden + "/status-changes", Map.of("toStatus",
				"DUPLICATE", "expectedVersion", version(hidden), "reason", "Trùng", "duplicateOfLeadId", b));
		assertEquals(200, hiddenToB.status(), hiddenToB.rawBody());
		long versionB = version(b);
		int activitiesB = activityCount(b);
		Map<String, Object> close = Map.of("toStatus", "DUPLICATE", "expectedVersion", versionB, "reason", "Trùng",
				"duplicateOfLeadId", c);

		Result forSale = api.post(sale1, LEADS + "/" + b + "/status-changes", close);
		Result forLeader = api.post(saleLeader, LEADS + "/" + b + "/status-changes", close);

		Set<String> otherStatuses = Set.of("CONTACTED", "ON_HOLD", "REJECTED", "WITHDRAWN");
		assertTransitionError(forSale, "toStatus", otherStatuses);
		assertTransitionError(forLeader, "toStatus", otherStatuses);
		assertEquals(withoutCorrelationId(forLeader.body()), withoutCorrelationId(forSale.body()));
		assertFalse(forSale.rawBody().contains(hidden), "the hidden duplicate is never named");
		assertFalse(forLeader.rawBody().contains(hidden), "the duplicate is never named");
		assertEquals("ASSIGNED", status(b));
		assertEquals(versionB, version(b));
		assertEquals(activitiesB, activityCount(b));
	}

	// ==================== Q9-9: notes ====================

	/** Q9-9: a note alone adds a NOTE_ADDED entry and leaves the lead row, and its version, as they were. */
	@Test
	void note_withoutNextAction_addsActivityAndKeepsVersion() throws Exception {
		String lead = submit(SON_TRA);

		Result result = api.post(sale1, LEADS + "/" + lead + "/activities", Map.of("note", "  Đã gọi, hẹn chiều  "));

		assertEquals(201, result.status(), result.rawBody());
		assertEquals(List.of("activity", "lead"), fieldNames(result.body()));
		JsonNode activity = result.body().path("activity");
		assertEquals("NOTE_ADDED", activity.path("type").asString());
		assertEquals("Đã gọi, hẹn chiều", activity.path("note").asString());
		assertEquals(sale1.userId(), activity.path("actorUserId").asString());
		assertTrue(activity.path("nextActionAt").isNull());
		assertNotNull(activity.path("occurredAt").asString());
		assertEquals(SUMMARY_FIELDS, fieldNames(result.body().path("lead")));
		assertEquals(0L, result.body().path("lead").path("version").asLong());
		assertTrue(result.body().path("lead").path("nextActionAt").isNull());
		assertEquals(0L, version(lead));
		assertEquals(1, count("select count(*) from owner_lead_activities where lead_id = ? and type = 'NOTE_ADDED'",
				lead));
	}

	/**
	 * Q9-9, acquisition-owner-lead-queue BR-8: a note with a next action time also sets it on the lead, which gets a
	 * new version.
	 */
	@Test
	void note_withNextAction_updatesNextActionAtAndBumpsVersion() throws Exception {
		String lead = submit(SON_TRA);

		Result result = api.post(sale1, LEADS + "/" + lead + "/activities",
				Map.of("note", "Hẹn khảo sát", "nextActionAt", NEXT_ACTION.toString()));

		assertEquals(201, result.status(), result.rawBody());
		assertEquals(NEXT_ACTION, Instant.parse(result.body().path("activity").path("nextActionAt").asString()));
		JsonNode summary = result.body().path("lead");
		assertEquals(1L, summary.path("version").asLong());
		assertEquals(NEXT_ACTION, Instant.parse(summary.path("nextActionAt").asString()));
		assertEquals(1L, version(lead));
		assertEquals(NEXT_ACTION, ((Timestamp) jdbc.queryForObject(
				"select next_action_at from owner_leads where id = ?", Timestamp.class, lead)).toInstant());
	}

	/** SV-245: without an Idempotency-Key two equal notes are two notes ("called, no answer" twice), never one. */
	@Test
	void note_sameTextTwiceWithoutKey_savesTwoRows() throws Exception {
		String lead = submit(SON_TRA);

		for (int time = 1; time <= 2; time++) {
			Result result = api.post(sale1, LEADS + "/" + lead + "/activities", Map.of("note", "Gọi không nghe máy"));
			assertEquals(201, result.status(), result.rawBody());
			assertNull(result.header("Idempotent-Replayed"));
		}

		assertEquals(2, count("select count(*) from owner_lead_activities where lead_id = ? and type = 'NOTE_ADDED'",
				lead));
	}

	@Test
	void note_blank_returns400OnNote() throws Exception {
		String lead = submit(SON_TRA);

		assertValidationError(api.post(sale1, LEADS + "/" + lead + "/activities", Map.of("note", "   ")), "note");
		assertValidationError(api.post(sale1, LEADS + "/" + lead + "/activities", Map.of()), "note");
		assertValidationError(api.post(sale1, LEADS + "/" + lead + "/activities", Map.of("note", "a".repeat(2001))),
				"note");

		assertEquals(2, activityCount(lead));
	}

	// ==================== the call-back of a lead (acquisition-owner-lead-queue-ui DS-4, DS-7, DS-8) ====================

	/** DS-4: a note sets the call-back on the lead; the list, the detail and the entry show it. */
	@Test
	void note_newTime_isInListDetailAndHistory() throws Exception {
		String lead = submit(SON_TRA);

		Result result = api.post(sale1, LEADS + "/" + lead + "/activities",
				Map.of("note", "Hẹn gọi lại", "nextActionAt", NEXT_ACTION.toString()));

		assertEquals(201, result.status(), result.rawBody());
		assertCallBackShown(lead, "NOTE_ADDED");
	}

	/** DS-4: so does a move to another open status. */
	@Test
	void statusChange_newTime_isInListDetailAndHistory() throws Exception {
		String lead = submit(SON_TRA);

		Result result = api.post(sale1, LEADS + "/" + lead + "/status-changes",
				Map.of("toStatus", "CONTACTED", "expectedVersion", 0, "nextActionAt", NEXT_ACTION.toString()));

		assertEquals(200, result.status(), result.rawBody());
		assertCallBackShown(lead, "STATUS_CHANGED");
	}

	private void assertCallBackShown(String lead, String type) throws Exception {
		JsonNode row = item(okList(sale1, "?size=100"), lead);
		assertEquals(NEXT_ACTION.toString(), row.path("nextActionAt").asString());
		JsonNode detail = okDetail(sale1, lead);
		assertEquals(NEXT_ACTION.toString(), detail.path("nextActionAt").asString());
		Result history = api.get(sale1, LEADS + "/" + lead + "/activities");
		assertEquals(200, history.status(), history.rawBody());
		JsonNode newest = history.body().path("items").get(0);
		assertEquals(type, newest.path("type").asString());
		assertEquals(NEXT_ACTION.toString(), newest.path("nextActionAt").asString());
		assertTrue(newest.path("completedNextActionAt").isNull(), newest.toString());
	}

	/**
	 * DS-8: a new and an ended time together are a 400 on completedNextActionAt before the lead is looked up, on a note
	 * and on an open and a closing status change, and change nothing.
	 */
	@Test
	void bothTimes_unknownLead_isBadRequestBeforeNotFound() throws Exception {
		String lead = submit(SON_TRA);
		String later = NEXT_ACTION.plusSeconds(3600).toString();
		assertEquals(201, api.post(sale1, LEADS + "/" + lead + "/activities",
				Map.of("note", "Hẹn gọi lại", "nextActionAt", NEXT_ACTION.toString())).status());
		int before = activityCount(lead);

		for (String id : List.of("01JZZZZZZZZZZZZZZZZZZZZZZZ", lead)) {
			assertValidationError(api.post(sale1, LEADS + "/" + id + "/activities", Map.of("note", "Đã gọi",
					"nextActionAt", later, "completedNextActionAt", NEXT_ACTION.toString())), "completedNextActionAt");
			assertValidationError(api.post(sale1, LEADS + "/" + id + "/status-changes", Map.of("toStatus", "CONTACTED",
					"expectedVersion", 1, "nextActionAt", later, "completedNextActionAt", NEXT_ACTION.toString())),
					"completedNextActionAt");
			assertValidationError(api.post(sale1, LEADS + "/" + id + "/status-changes", Map.of("toStatus", "REJECTED",
					"expectedVersion", 1, "reason", "Không phù hợp", "nextActionAt", later,
					"completedNextActionAt", NEXT_ACTION.toString())), "completedNextActionAt");
		}

		assertEquals("ASSIGNED", status(lead));
		assertEquals(1L, version(lead));
		assertEquals(before, activityCount(lead));
		assertEquals(NEXT_ACTION.toString(), okDetail(sale1, lead).path("nextActionAt").asString());
	}

	/** DS-8: on a closing change the ended time alone is ignored; the close ends the call-back by itself. */
	@Test
	void endedTime_closingStatusChange_isIgnored() throws Exception {
		String lead = submit(SON_TRA);
		assertEquals(201, api.post(sale1, LEADS + "/" + lead + "/activities",
				Map.of("note", "Hẹn gọi lại", "nextActionAt", NEXT_ACTION.toString())).status());

		Result closed = api.post(sale1, LEADS + "/" + lead + "/status-changes", Map.of("toStatus", "REJECTED",
				"expectedVersion", 1, "reason", "Không phù hợp", "completedNextActionAt", NEXT_ACTION.toString()));

		assertEquals(200, closed.status(), closed.rawBody());
		assertTrue(closed.body().path("nextActionAt").isNull());
		JsonNode activities = api.history(sale1, lead);
		assertEquals("STATUS_CHANGED", activities.get(activities.size() - 1).path("type").asString());
		assertTrue(activities.get(activities.size() - 1).path("completedNextActionAt").isNull());
	}

	/** DS-14, acquisition-owner-lead-queue BR-1, BR-2: the lead of someone else is a 404 and keeps its call-back. */
	@Test
	void endedTime_leadOfSomeoneElse_isNotFoundAndChangesNothing() throws Exception {
		String lead = submit(SON_TRA);
		assertEquals(201, api.post(sale1, LEADS + "/" + lead + "/activities",
				Map.of("note", "Hẹn gọi lại", "nextActionAt", NEXT_ACTION.toString())).status());
		int before = activityCount(lead);

		Result note = api.post(sale2, LEADS + "/" + lead + "/activities",
				Map.of("note", "Đã gọi", "completedNextActionAt", NEXT_ACTION.toString()));
		Result change = api.post(sale2, LEADS + "/" + lead + "/status-changes", Map.of("toStatus", "CONTACTED",
				"expectedVersion", 1, "completedNextActionAt", NEXT_ACTION.toString()));
		Result unknown = api.post(sale2, LEADS + "/01JZZZZZZZZZZZZZZZZZZZZZZZ/activities",
				Map.of("note", "Đã gọi", "completedNextActionAt", NEXT_ACTION.toString()));

		for (Result refused : List.of(note, change, unknown)) {
			assertEquals(404, refused.status(), refused.rawBody());
			assertEquals("NOT_FOUND", refused.body().path("code").asString());
			assertEquals(unknown.body().path("message"), refused.body().path("message"));
		}
		assertEquals(before, activityCount(lead));
		assertEquals(1L, version(lead));
		assertEquals(NEXT_ACTION.toString(), okDetail(sale1, lead).path("nextActionAt").asString());
	}

	// ==================== SV-087: text the database cannot store ====================

	/** SV-087: PostgreSQL refuses U+0000 in text, so it is a 400 on the field, never a 500, and changes nothing. */
	@Test
	void staffCommands_nulInAnyText_return400OnThatFieldAndChangeNothing() throws Exception {
		String lead = submit(SON_TRA);
		String original = submit(AN_HAI);
		String path = LEADS + "/" + lead;
		String nul = "Đã\u0000gọi";

		assertValidationError(api.post(sale1, path + "/activities", Map.of("note", nul)), "note");
		assertValidationError(api.post(sale1, path + "/activities",
				Map.of("note", nul, "nextActionAt", NEXT_ACTION.toString())), "note");
		assertValidationError(api.post(saleLeader, path + "/assign",
				Map.of("assigneeUserId", sale2.userId(), "expectedVersion", 0, "note", nul)), "note");
		assertValidationError(api.post(saleLeader, path + "/assign",
				Map.of("assigneeUserId", "A\u0000", "expectedVersion", 0)), "assigneeUserId");
		assertValidationError(api.post(saleLeader, LEADS + "/assignments", Map.of("assigneeUserId", sale2.userId(),
				"note", nul, "leads", List.of(Map.of("leadId", lead, "expectedVersion", 0)))), "note");
		assertValidationError(api.post(saleLeader, LEADS + "/assignments", Map.of("assigneeUserId", "A\u0000",
				"leads", List.of(Map.of("leadId", lead, "expectedVersion", 0)))), "assigneeUserId");
		assertValidationError(api.post(sale1, path + "/status-changes",
				Map.of("toStatus", "REJECTED", "expectedVersion", 0, "reason", nul)), "reason");
		assertValidationError(api.post(sale1, path + "/status-changes",
				Map.of("toStatus", "CONTACTED", "expectedVersion", 0, "note", nul)), "note");
		assertValidationError(api.post(saleLeader, path + "/status-changes", Map.of("toStatus", "DUPLICATE",
				"expectedVersion", 0, "reason", "Trùng", "duplicateOfLeadId", original + "\u0000")),
				"duplicateOfLeadId");

		assertEquals("ASSIGNED", status(lead));
		assertEquals(0L, version(lead));
		assertEquals(sale1.userId(), assignee(lead));
		assertEquals(2, activityCount(lead));
	}

	/** SV-087: the same for the values of a query, a path and a territory. */
	@Test
	void staffParameters_nul_neverReachTheDatabase() throws Exception {
		assertValidationError(api.get(saleLeader, LEADS + "?scope=all&wardCode=%00"), "wardCode");
		assertValidationError(api.get(saleLeader, LEADS + "?scope=all&assigneeUserId=A%00"), "assigneeUserId");
		assertValidationError(api.get(saleLeader, LEADS + "?scope=all&requestCode=%00"), "requestCode");
		assertValidationError(api.get(saleLeader, TERRITORIES + "?provinceCode=48%00"), "provinceCode");
		assertValidationError(api.put(admin, TERRITORIES + "/" + AN_HAI, Map.of("userId", "A\u0000")), "userId");
		assertEquals(400, api.put(admin, TERRITORIES + "/%00", Map.of("userId", sale1.userId())).status());
		assertEquals(400, api.delete(admin, TERRITORIES + "/%00").status());
		assertEquals(400, api.get(saleLeader, LEADS + "/%00").status());
	}

	// ==================== W9-18: nothing is public ====================

	/** W9-18: all eight staff paths answer 401 without a token, before any input is looked at. */
	@Test
	void anyEndpoint_withoutToken_returns401() throws Exception {
		String lead = submit(SON_TRA);

		assertSecurityBody(api.get(null, LEADS), 401);
		assertSecurityBody(api.get(null, LEADS + "/" + lead), 401);
		assertSecurityBody(api.post(null, LEADS + "/" + lead + "/assign",
				Map.of("assigneeUserId", sale2.userId(), "expectedVersion", 0)), 401);
		assertSecurityBody(api.post(null, LEADS + "/" + lead + "/status-changes",
				Map.of("toStatus", "CONTACTED", "expectedVersion", 0)), 401);
		assertSecurityBody(api.post(null, LEADS + "/" + lead + "/activities", Map.of("note", "Đã gọi")), 401);
		assertSecurityBody(api.get(null, TERRITORIES + "?provinceCode=48"), 401);
		assertSecurityBody(api.put(null, TERRITORIES + "/" + AN_HAI, Map.of("userId", sale1.userId())), 401);
		assertSecurityBody(api.delete(null, TERRITORIES + "/" + SON_TRA), 401);

		assertEquals(0, accessLogs(lead));
		assertEquals(2, activityCount(lead));
		assertEquals(List.of(sale1.userId()), jdbc.queryForList(
				"select user_id from sale_territories where ward_code = ?", String.class, SON_TRA));
		assertEquals(0, count("select count(*) from sale_territories where ward_code = ?", AN_HAI));
	}

	// ==================== acquisition-owner-lead-queue-ui: staff names (W11-4) ====================

	/** W11-4: list items and detail carry the assignee's full name next to the id; an unassigned lead has null. */
	@Test
	void listAndDetailCarryAssigneeName() throws Exception {
		TestUser leader = namedLoggedIn("Lê Thị Trưởng Nhóm", UserStatus.ACTIVE, "SALE_LEADER");
		TestUser holder = namedLoggedIn("Nguyễn Văn Ánh", UserStatus.ACTIVE, "SALE");
		String assigned = submit(AN_HAI);
		String free = submit(AN_HAI);
		assignTo(leader, assigned, holder);

		JsonNode leaderItem = item(okList(leader, "?scope=all&size=100"), assigned);
		assertEquals(holder.userId(), leaderItem.path("assignedUserId").asString());
		assertEquals("Nguyễn Văn Ánh", leaderItem.path("assignedUserName").asString());
		JsonNode ownItem = item(okList(holder, "?scope=mine&size=100"), assigned);
		assertEquals("Nguyễn Văn Ánh", ownItem.path("assignedUserName").asString());
		JsonNode freeItem = item(okList(leader, "?scope=all&size=100"), free);
		assertTrue(freeItem.has("assignedUserName"), "the property is present, with a null value");
		assertTrue(freeItem.path("assignedUserName").isNull());
		JsonNode detail = okDetail(holder, assigned);
		assertEquals(holder.userId(), detail.path("assignedUserId").asString());
		assertEquals("Nguyễn Văn Ánh", detail.path("assignedUserName").asString());
		assertTrue(okDetail(leader, free).path("assignedUserName").isNull());
	}

	/** W11-4: a REASSIGNED row names actor L, from A and to B; ids stay in the answer. */
	@Test
	void activitiesCarryActorAndAssigneeNames() throws Exception {
		TestUser leader = namedLoggedIn("Lê Thị Trưởng Nhóm", UserStatus.ACTIVE, "SALE_LEADER");
		TestUser a = namedLoggedIn("Nguyễn Văn A", UserStatus.ACTIVE, "SALE");
		TestUser b = namedLoggedIn("Trần Thị B", UserStatus.ACTIVE, "SALE");
		String lead = submit(AN_HAI);
		assignTo(leader, lead, a);
		assignTo(leader, lead, b);

		JsonNode history = api.history(leader, lead);

		assertEquals(List.of("SUBMITTED", "ASSIGNED", "REASSIGNED"), types(history));
		JsonNode first = history.get(1);
		assertEquals("Lê Thị Trưởng Nhóm", first.path("actorName").asString());
		assertTrue(first.path("fromAssigneeName").isNull());
		assertEquals("Nguyễn Văn A", first.path("toAssigneeName").asString());
		JsonNode move = history.get(2);
		assertEquals(leader.userId(), move.path("actorUserId").asString());
		assertEquals("Lê Thị Trưởng Nhóm", move.path("actorName").asString());
		assertEquals(a.userId(), move.path("fromAssigneeId").asString());
		assertEquals("Nguyễn Văn A", move.path("fromAssigneeName").asString());
		assertEquals(b.userId(), move.path("toAssigneeId").asString());
		assertEquals("Trần Thị B", move.path("toAssigneeName").asString());
		assertEquals("Trần Thị B", okDetail(leader, lead).path("assignedUserName").asString());
	}

	/** W11-4: assign, status-change and note answers carry the names; the note's activity names its actor. */
	@Test
	void commandResponsesCarryNames() throws Exception {
		TestUser leader = namedLoggedIn("Lê Thị Trưởng Nhóm", UserStatus.ACTIVE, "SALE_LEADER");
		TestUser holder = namedLoggedIn("Nguyễn Văn Ánh", UserStatus.ACTIVE, "SALE");
		String lead = submit(AN_HAI);

		Result assigned = assignTo(leader, lead, holder);
		assertEquals(holder.userId(), assigned.body().path("assignedUserId").asString());
		assertEquals("Nguyễn Văn Ánh", assigned.body().path("assignedUserName").asString());

		Result changed = api.post(holder, LEADS + "/" + lead + "/status-changes",
				Map.of("toStatus", "CONTACTED", "expectedVersion", version(lead)));
		assertEquals(200, changed.status(), changed.rawBody());
		assertEquals("Nguyễn Văn Ánh", changed.body().path("assignedUserName").asString());

		Result note = api.post(holder, LEADS + "/" + lead + "/activities", Map.of("note", "Đã gọi"));
		assertEquals(201, note.status(), note.rawBody());
		JsonNode activity = note.body().path("activity");
		assertEquals(holder.userId(), activity.path("actorUserId").asString());
		assertEquals("Nguyễn Văn Ánh", activity.path("actorName").asString());
		assertTrue(activity.has("fromAssigneeName") && activity.path("fromAssigneeName").isNull());
		assertTrue(activity.has("toAssigneeName") && activity.path("toAssigneeName").isNull());
		assertEquals("Nguyễn Văn Ánh", note.body().path("lead").path("assignedUserName").asString());
	}

	/** W11-4, acquisition-owner-lead-queue-ui C-35: a person who lost SALE, was locked or soft-deleted keeps the name in old leads and history. */
	@Test
	void namesSurviveRoleLossLockAndSoftDelete() throws Exception {
		TestUser leader = namedLoggedIn("Lê Thị Trưởng Nhóm", UserStatus.ACTIVE, "SALE_LEADER");
		TestUser a = namedLoggedIn("Nguyễn Văn Cũ", UserStatus.ACTIVE, "SALE");
		String lead = submit(AN_HAI);
		assignTo(leader, lead, a);
		assertNamesStay(leader, lead, a);

		assertEquals(1, jdbc.update("delete from user_roles where user_id = ? "
				+ "and role_id = (select id from roles where name = 'SALE')", a.userId()));
		assertNamesStay(leader, lead, a);

		assertEquals(1, jdbc.update("update users set user_status = 'LOCK' where id = ?", a.userId()));
		assertNamesStay(leader, lead, a);

		assertEquals(1, jdbc.update("update users set deleted_at = now() where id = ?", a.userId()));
		assertNamesStay(leader, lead, a);
	}

	/** W11-4: an id with no users row gives a null name; the id is still in the answer. */
	@Test
	void unknownIdGivesNullName() throws Exception {
		TestUser leader = namedLoggedIn("Lê Thị Trưởng Nhóm", UserStatus.ACTIVE, "SALE_LEADER");
		String lead = submit(AN_HAI);
		String ghost = ulidGenerator.generateId();
		assertEquals(1, jdbc.update("update owner_leads set assigned_user_id = ?, status = 'ASSIGNED' where id = ?",
				ghost, lead));

		JsonNode detail = okDetail(leader, lead);
		JsonNode item = item(okList(leader, "?scope=all&size=100"), lead);

		assertEquals(ghost, detail.path("assignedUserId").asString());
		assertTrue(detail.has("assignedUserName") && detail.path("assignedUserName").isNull());
		assertEquals(ghost, item.path("assignedUserId").asString());
		assertTrue(item.has("assignedUserName") && item.path("assignedUserName").isNull());
	}

	/** W11-4: the owner (SUBMITTED) and the system (AUTO_ASSIGNED) have no actor name; the new holder is named. */
	@Test
	void systemAndSubmitterActorNull() throws Exception {
		TestUser leader = namedLoggedIn("Lê Thị Trưởng Nhóm", UserStatus.ACTIVE, "SALE_LEADER");
		String lead = submit(SON_TRA);

		JsonNode history = api.history(leader, lead);

		assertEquals(List.of("SUBMITTED", "AUTO_ASSIGNED"), types(history));
		for (JsonNode activity : history) {
			assertTrue(activity.path("actorUserId").isNull(), activity.toString());
			assertTrue(activity.has("actorName") && activity.path("actorName").isNull(), activity.toString());
		}
		assertTrue(history.get(0).path("toAssigneeName").isNull());
		assertEquals(sale1.userId(), history.get(1).path("toAssigneeId").asString());
		assertEquals("W9 SALE", history.get(1).path("toAssigneeName").asString());
	}

	// ==================== acquisition-owner-lead-queue-ui W14: lastActivityAt ====================

	/**
	 * W14-1: the list item carries the time of the lead's latest history entry: SUBMITTED in a ward without holder,
	 * AUTO_ASSIGNED in a held ward, then the time of a plain note, which leaves owner_leads.updated_at as it is.
	 */
	@Test
	void list_lastActivityAt_followsHistory() throws Exception {
		String free = submit(AN_HAI);
		String held = submit(SON_TRA);

		assertEquals(activityTime(free, "SUBMITTED"), listedLastActivityAt(saleLeader, free));
		assertEquals(activityTime(held, "AUTO_ASSIGNED"), listedLastActivityAt(saleLeader, held));

		Timestamp updatedAt = updatedAt(held);
		Result note = api.post(sale1, LEADS + "/" + held + "/activities", Map.of("note", "Đã gọi"));
		assertEquals(201, note.status(), note.rawBody());

		assertEquals(activityTime(held, "NOTE_ADDED"), listedLastActivityAt(saleLeader, held));
		assertEquals(activityTime(held, "NOTE_ADDED"), listedLastActivityAt(sale1, held));
		assertEquals(updatedAt, updatedAt(held), "a note without a next action does not touch the lead row");
	}

	/**
	 * W14-2: the assign, status change and note answers carry the same lastActivityAt text as the next list call (the
	 * stored microseconds, not the clock reading); a second assign to the same person returns the unchanged value.
	 */
	@Test
	void commandResponses_lastActivityAt_matchesNextListCall() throws Exception {
		String lead = submit(AN_HAI);

		Result assigned = assignTo(saleLeader, lead, sale1);
		assertEquals(listedLastActivityAtText(saleLeader, lead), assigned.body().path("lastActivityAt").asString());
		assertEquals(activityTime(lead, "ASSIGNED"), Instant.parse(assigned.body().path("lastActivityAt").asString()));

		Result again = assignTo(saleLeader, lead, sale1);
		assertEquals(assigned.body().path("lastActivityAt").asString(), again.body().path("lastActivityAt").asString());

		Result changed = api.post(sale1, LEADS + "/" + lead + "/status-changes",
				Map.of("toStatus", "CONTACTED", "expectedVersion", version(lead)));
		assertEquals(200, changed.status(), changed.rawBody());
		assertEquals(listedLastActivityAtText(sale1, lead), changed.body().path("lastActivityAt").asString());
		assertEquals(activityTime(lead, "STATUS_CHANGED"),
				Instant.parse(changed.body().path("lastActivityAt").asString()));

		Result note = api.post(sale1, LEADS + "/" + lead + "/activities", Map.of("note", "Hẹn gọi lại"));
		assertEquals(201, note.status(), note.rawBody());
		assertEquals(listedLastActivityAtText(sale1, lead),
				note.body().path("lead").path("lastActivityAt").asString());
		assertEquals(activityTime(lead, "NOTE_ADDED"),
				Instant.parse(note.body().path("lead").path("lastActivityAt").asString()));
	}

	/** W14-3: opening the lead writes an access-log row but does not move lastActivityAt; the detail has no field. */
	@Test
	void detailOpen_doesNotMoveLastActivityAt() throws Exception {
		String lead = submit(SON_TRA);
		String before = listedLastActivityAtText(sale1, lead);

		JsonNode detail = okDetail(sale1, lead);

		assertFalse(detail.has("lastActivityAt"));
		assertEquals(1, accessLogs(lead));
		assertEquals(before, listedLastActivityAtText(sale1, lead));
	}

	private String listedLastActivityAtText(TestUser caller, String leadId) throws Exception {
		JsonNode item = item(okList(caller, "?requestCode=" + requestCode(leadId)
				+ (caller == sale1 ? "" : "&scope=all")), leadId);
		assertTrue(item.path("lastActivityAt").isString(), item.toString());
		return item.path("lastActivityAt").asString();
	}

	private Instant listedLastActivityAt(TestUser caller, String leadId) throws Exception {
		return Instant.parse(listedLastActivityAtText(caller, leadId));
	}

	/** The time of the lead's only (or latest) history entry of that type, as stored. */
	private Instant activityTime(String leadId, String type) {
		return jdbc.queryForObject("select max(occurred_at) from owner_lead_activities where lead_id = ? and type = ?",
				Timestamp.class, leadId, type).toInstant();
	}

	private Timestamp updatedAt(String leadId) {
		return jdbc.queryForObject("select updated_at from owner_leads where id = ?", Timestamp.class, leadId);
	}

	private Result assignTo(TestUser leader, String lead, TestUser holder) throws Exception {
		Result assigned = api.post(leader, LEADS + "/" + lead + "/assign",
				Map.of("assigneeUserId", holder.userId(), "expectedVersion", version(lead)));
		assertEquals(200, assigned.status(), assigned.rawBody());
		return assigned;
	}

	/** The name of the assignee is the same in the list item, the detail and the history row of the assignment. */
	private void assertNamesStay(TestUser leader, String lead, TestUser a) throws Exception {
		JsonNode detail = okDetail(leader, lead);
		assertEquals(a.userId(), detail.path("assignedUserId").asString());
		assertEquals("Nguyễn Văn Cũ", detail.path("assignedUserName").asString());
		assertEquals("Nguyễn Văn Cũ", api.history(leader, lead).get(1).path("toAssigneeName").asString());
		assertEquals("Nguyễn Văn Cũ",
				item(okList(leader, "?scope=all&size=100"), lead).path("assignedUserName").asString());
	}

	// ==================== list filters requestCode and assigneeUserId (W11-7, W11-8) ====================

	/**
	 * W11-7, acquisition-owner-lead-queue-ui C-21: the code is found whatever its case and outer spaces, in every
	 * scope, and only when the lead is in that scope for the caller.
	 */
	@Test
	void requestCodeFindsVisibleLead() throws Exception {
		String lead = submit(SON_TRA);
		submit(SON_TRA);
		String code = requestCode(lead);

		Result typed = okList(saleLeader, "?scope=all&requestCode=%20" + code.toLowerCase(Locale.ROOT) + "%20");
		assertEquals(List.of(lead), ids(typed));
		assertEquals(1, typed.body().path("totalElements").asInt());
		assertEquals(List.of(lead), ids(okList(sale1, "?requestCode=" + code)));
		assertEquals(List.of(lead), ids(okList(sale1, "?scope=mine&requestCode=" + code)));
		// the scope still applies: the lead is sale1's, so it is not in the leader's own or the unassigned list
		assertEquals(List.of(), ids(okList(saleLeader, "?scope=mine&requestCode=" + code)));
		assertEquals(List.of(), ids(okList(saleLeader, "?scope=unassigned&requestCode=" + code)));
		String unassigned = submit(AN_HAI);
		assertEquals(List.of(unassigned),
				ids(okList(saleLeader, "?scope=unassigned&requestCode=" + requestCode(unassigned))));
	}

	/**
	 * W11-7, acquisition-owner-lead-queue BR-2: a SALE asking for another person's code gets exactly the page of a code
	 * nobody has, so the answer never tells that the hidden lead exists.
	 */
	@Test
	void requestCodeOfHiddenLeadLooksUnknown() throws Exception {
		// sale1 holds a lead, so a 0-item answer can only come from the code filter, not from an empty "mine" scope
		String own = submit(SON_TRA);
		assertTrue(ids(okList(sale1, "?scope=mine&size=100")).contains(own));
		String others = submit(NGU_HANH_SON);
		String unused = "SV-ZZZZ-ZZZZ";
		assertEquals(0, count("select count(*) from owner_leads where request_code = ?", unused));

		Result hidden = okList(sale1, "?scope=mine&requestCode=" + requestCode(others));
		Result unknown = okList(sale1, "?scope=mine&requestCode=" + unused);

		assertEquals(0, hidden.body().path("totalElements").asInt(), hidden.rawBody());
		assertEquals(List.of(), ids(hidden));
		assertEquals(unknown.rawBody(), hidden.rawBody());
	}

	/** W11-7: a code that is not SV-XXXX-XXXX in the request-code alphabet (no 0, O, 1, I) or has inner spaces is 400;
	 * so is an empty or blank value (clients omit the parameter). */
	@Test
	void requestCodeBadFormat() throws Exception {
		for (String bad : List.of("SV-ABCD", "SV-AB%20CD-EFGH", "SV-0000-0000", "SV-ABCD-EFGHI", "XX-ABCD-EFGH",
				"SV-ABCD-EFG1", "", "%20")) {
			assertValidationError(api.get(saleLeader, LEADS + "?scope=all&requestCode=" + bad), "requestCode");
			assertValidationError(api.get(sale1, LEADS + "?requestCode=" + bad), "requestCode");
		}
	}

	/** Check order: the format of requestCode is checked (400) before the SALE scope rule (403). */
	@Test
	void saleWithScopeAllAndBadRequestCode400() throws Exception {
		assertValidationError(api.get(sale1, LEADS + "?scope=all&requestCode=SV-ABCD"), "requestCode");
		assertValidationError(api.get(sale1, LEADS + "?scope=unassigned&requestCode=SV-0000-0000"), "requestCode");
	}

	/** W11-8, acquisition-owner-lead-queue-ui C-27: with scope=all only that person's leads come back. */
	@Test
	void assigneeFilterWithScopeAll() throws Exception {
		String ofSale1 = submit(SON_TRA);
		String ofSale2 = submit(NGU_HANH_SON);
		String unassigned = submit(AN_HAI);

		for (TestUser caller : List.of(saleLeader, salesManager, admin, superAdmin)) {
			Result result = okList(caller, "?scope=all&size=100&assigneeUserId=" + sale1.userId());
			List<String> found = ids(result);
			assertTrue(found.contains(ofSale1), caller.toString());
			assertFalse(found.contains(ofSale2) || found.contains(unassigned), caller.toString());
			result.body().path("items").forEach(item ->
					assertEquals(sale1.userId(), item.path("assignedUserId").asString()));
		}
		// it combines with the other filters, and an id nobody holds gives an empty page
		assertEquals(List.of(), ids(okList(saleLeader,
				"?scope=all&assigneeUserId=" + sale1.userId() + "&requestCode=" + requestCode(ofSale2))));
		assertEquals(List.of(ofSale1), ids(okList(saleLeader,
				"?scope=all&assigneeUserId=" + sale1.userId() + "&requestCode=" + requestCode(ofSale1))));
		Result ghost = okList(saleLeader, "?scope=all&assigneeUserId=" + ulidGenerator.generateId());
		assertEquals(0, ghost.body().path("totalElements").asInt(), ghost.rawBody());
	}

	/** W11-8: assigneeUserId means nothing outside scope=all (mine is the default scope). */
	@Test
	void assigneeFilterRejectedOutsideAll() throws Exception {
		for (TestUser caller : List.of(saleLeader, admin)) {
			assertValidationError(api.get(caller, LEADS + "?assigneeUserId=" + sale1.userId()), "assigneeUserId");
			assertValidationError(api.get(caller, LEADS + "?scope=mine&assigneeUserId=" + sale1.userId()),
					"assigneeUserId");
			assertValidationError(api.get(caller, LEADS + "?scope=unassigned&assigneeUserId=" + sale1.userId()),
					"assigneeUserId");
		}
	}

	/** W11-8: a SALE is refused the scope first (403), so the leaders-only parameter is never looked at. */
	@Test
	void saleWithScopeAllAndAssignee403() throws Exception {
		assertSecurityBody(api.get(sale1, LEADS + "?scope=all&assigneeUserId=" + sale2.userId()), 403);
		assertSecurityBody(api.get(sale1, LEADS + "?scope=unassigned&assigneeUserId=x"), 403);
	}

	/** W11-8: a SALE inside its own scope who sends assigneeUserId gets the 400 on that parameter. */
	@Test
	void saleWithScopeMineAndAssignee400() throws Exception {
		assertValidationError(api.get(sale1, LEADS + "?scope=mine&assigneeUserId=" + sale2.userId()),
				"assigneeUserId");
		assertValidationError(api.get(sale1, LEADS + "?assigneeUserId=" + sale1.userId()), "assigneeUserId");
	}

	/** W11-8: 1 to 26 characters; the length is a format error, checked before the SALE scope rule. */
	@Test
	void assigneeTooLong400() throws Exception {
		String tooLong = "A".repeat(27);
		assertValidationError(api.get(saleLeader, LEADS + "?scope=all&assigneeUserId=" + tooLong), "assigneeUserId");
		assertValidationError(api.get(sale1, LEADS + "?scope=all&assigneeUserId=" + tooLong), "assigneeUserId");
		assertValidationError(api.get(saleLeader, LEADS + "?scope=all&assigneeUserId="), "assigneeUserId");
		assertEquals(200, api.get(saleLeader, LEADS + "?scope=all&assigneeUserId=" + "A".repeat(26)).status());
	}

	private String requestCode(String leadId) {
		return jdbc.queryForObject("select request_code from owner_leads where id = ?", String.class, leadId);
	}

	// ==================== Helpers ====================

	private TestUser namedLoggedIn(String fullName, UserStatus status, String... roles) throws Exception {
		TestUser user = api.createUser(fullName, status, roles);
		userIds.add(user.userId());
		return api.logIn(user);
	}

	private TestUser loggedIn(String role) throws Exception {
		return api.logIn(created(UserStatus.ACTIVE, role));
	}

	private TestUser created(UserStatus status, String... roles) {
		TestUser user = api.createUser(status, roles);
		userIds.add(user.userId());
		return user;
	}

	private void territory(String wardCode, TestUser holder) {
		jdbc.update("insert into sale_territories (ward_code, user_id, assigned_by, assigned_at) values (?, ?, ?, now())",
				wardCode, holder.userId(), holder.userId());
	}

	private static String nextPhone() {
		String digits = "0961" + String.format("%06d", PHONE_SEQUENCE.getAndIncrement());
		return digits.substring(0, 4) + " " + digits.substring(4, 7) + " " + digits.substring(7);
	}

	private String submit(String wardCode) throws Exception {
		String phone = nextPhone();
		return submit(wardCode, phone, PHONE_SEQUENCE.get() + " Nguyễn Văn Linh");
	}

	private String submit(String wardCode, String phone, String address) throws Exception {
		String leadId = AcquisitionApiTestSupport.leadId(jdbc, api.submitLead(wardCode, phone, address));
		leadIds.add(leadId);
		return leadId;
	}

	private Result okList(TestUser caller, String query) throws Exception {
		Result result = api.get(caller, LEADS + query);
		assertEquals(200, result.status(), result.rawBody());
		return result;
	}

	private JsonNode okDetail(TestUser caller, String leadId) throws Exception {
		Result result = api.get(caller, LEADS + "/" + leadId);
		assertEquals(200, result.status(), result.rawBody());
		return result.body();
	}

	private static List<String> ids(Result page) {
		List<String> ids = new ArrayList<>();
		page.body().path("items").forEach(item -> ids.add(item.path("id").asString()));
		return ids;
	}

	private static JsonNode item(Result page, String leadId) {
		for (JsonNode item : page.body().path("items")) {
			if (item.path("id").asString().equals(leadId)) {
				return item;
			}
		}
		throw new AssertionError("lead " + leadId + " is not in the page");
	}

	private static List<String> candidateIds(JsonNode detail) {
		List<String> ids = new ArrayList<>();
		detail.path("duplicateCandidates").forEach(candidate -> ids.add(candidate.path("id").asString()));
		return ids;
	}

	private static List<String> types(JsonNode activities) {
		List<String> types = new ArrayList<>();
		activities.forEach(activity -> types.add(activity.path("type").asString()));
		return types;
	}

	private static JsonNode withoutCorrelationId(JsonNode body) {
		ObjectNode copy = ((ObjectNode) body).deepCopy();
		copy.remove("correlationId");
		return copy;
	}

	private static List<String> errorFields(Result result) {
		List<String> fields = new ArrayList<>();
		result.body().path("errors").forEach(error -> fields.add(error.path("field").asString()));
		return fields;
	}

	private String status(String leadId) {
		return jdbc.queryForObject("select status from owner_leads where id = ?", String.class, leadId);
	}

	private String assignee(String leadId) {
		return jdbc.queryForObject("select assigned_user_id from owner_leads where id = ?", String.class, leadId);
	}

	private long version(String leadId) {
		Long version = jdbc.queryForObject("select version from owner_leads where id = ?", Long.class, leadId);
		return version == null ? -1 : version;
	}

	private int accessLogs(String leadId) {
		return count("select count(*) from owner_lead_access_logs where lead_id = ?", leadId);
	}

	private int activityCount(String leadId) {
		return count("select count(*) from owner_lead_activities where lead_id = ?", leadId);
	}

	private int count(String sql, Object... args) {
		Integer count = jdbc.queryForObject(sql, Integer.class, args);
		return count == null ? 0 : count;
	}

	private static void assertValidationError(Result result, String field) {
		assertEquals(400, result.status(), result.rawBody());
		assertEquals("VALIDATION_FAILED", result.body().path("code").asString(), result.rawBody());
		assertEquals(List.of(field), errorFields(result), result.rawBody());
		assertEquals(result.header("X-Correlation-Id"), result.body().path("correlationId").asString());
	}

	/**
	 * 409 INVALID_STATE_TRANSITION with one error on the field, listing exactly the allowed statuses. The messages
	 * are fixed sentences that never name the requested status.
	 */
	private static void assertTransitionError(Result result, String field, Set<String> allowed) {
		assertEquals(409, result.status(), result.rawBody());
		assertEquals("INVALID_STATE_TRANSITION", result.body().path("code").asString(), result.rawBody());
		assertEquals(List.of(field), errorFields(result), result.rawBody());
		JsonNode allowedValues = result.body().path("errors").get(0).path("allowedValues");
		assertTrue(allowedValues.isArray(), result.rawBody());
		Set<String> values = new HashSet<>();
		allowedValues.forEach(value -> values.add(value.asString()));
		assertEquals(allowed.size(), allowedValues.size(), result.rawBody());
		assertEquals(allowed, values, result.rawBody());
		String messages = result.body().path("message").asString() + " "
				+ result.body().path("errors").get(0).path("message").asString();
		for (String status : List.of("NEW", "ASSIGNED", "CONTACTED", "ON_HOLD", "QUALIFIED", "DUPLICATE", "REJECTED",
				"WITHDRAWN")) {
			assertFalse(messages.contains(status), messages);
		}
	}
}
