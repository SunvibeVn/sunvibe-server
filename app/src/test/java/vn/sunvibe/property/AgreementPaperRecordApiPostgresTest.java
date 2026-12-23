package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.brokerage.AgreementFixture;
import vn.sunvibe.brokerage.core.application.usecase.AgreementCommandUseCase;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperActivationStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.RecordingStatement;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * The paper record of a version locked for signing, and the record that its owner did not sign, over HTTP on PostgreSQL
 * (brokerage-agreement US-2 AC-1 to AC-5, US-3 AC-4; BR-5, BR-10, BR-16, BR-17; E-6, E-10; E05-S11 spec 4.1, 4.2, 4.6,
 * 4.7, criteria PR-1 to PR-10, NS-1 to NS-3, AV-7, DT-1, HI-1). The annotations of
 * {@link AgreementActivationLapseApiPostgresTest}, so both share one context and database, where the lapse and start jobs
 * run every hour and nothing changes by itself. A run of the lapse store stores every due row of that database and the
 * lapse class asserts its exact counts, so each test deletes every agreement it made (E05-S11 plan S11-P3). A time a
 * fixture moves back is taken from the JVM clock. Needs Docker.
 */
@TestPropertySource(properties = {"app.brokerage.lapse-delay=1h", "app.brokerage.start-delay=1h"})
class AgreementPaperRecordApiPostgresTest extends IntakeApiTestBase {

	private static final String AGREEMENTS = "/api/v1/staff/brokerage-agreements";
	private static final String PAPER_RECORDS = AGREEMENTS + "/paper-records";
	private static final String ME = "/api/v1/me/brokerage-agreements";
	private static final String UNKNOWN = "01JUNKNOWN0000000000000000";
	private static final String NUMBER = "HDMG-2026/031";
	private static final String OWNER_NAME = "Tran Thi B";
	private static final String NAME = "Nguyen Van A";
	private static final String TITLE = "Director";
	private static final String REASON = "The owner is abroad until spring.";
	private static final String FIELD_MESSAGE = "This value is not accepted.";
	private static final String NOT_AWAITING = "This version cannot be recorded now.";
	private static final String STALE = "This value is out of date.";
	private static final String GROUP_MESSAGE = "This group stops the agreement.";
	private static final Duration SEVEN_DAYS = Duration.ofDays(7);
	private static final Duration FOURTEEN_DAYS = Duration.ofDays(14);
	private static final Object ABSENT = new Object();
	private static final List<String> RECORD_KEYS = List.of("documentNumber", "documentType", "notSignedReason",
			"outcome", "ownerSignatoryName", "recordedAt", "signedOn", "sunvibeSignatoryName", "sunvibeSignatoryTitle");

	@Autowired
	private AgreementCommandUseCase commands;

	private final List<String> created = new ArrayList<>();
	private final List<String> owners = new ArrayList<>();

	@Override
	String phonePrefix() {
		return "0891";
	}

	@AfterEach
	void deleteAgreementsAndNotices() {
		AgreementFixture.delete(jdbc, created);
		created.clear();
		for (String owner : owners) {
			jdbc.update("delete from auth_email_notifications where user_id = ?", owner);
		}
		owners.clear();
	}

	// ==================== fixtures: the chain of E05-S2 to E05-S4 over HTTP ====================

	private record Chain(String leadId, TestUser owner, String propertyId, String unitId, String agreementId) {
	}

	private TestUser newOwner() throws Exception {
		TestUser owner = owner();
		owners.add(owner.userId());
		return owner;
	}

	/** A house lead of {@code sale} with a completed intake for this owner, and the Sale's complete draft on its unit. */
	private Chain drafted(TestUser owner) throws Exception {
		Passed passed = house(unique("Paper Street"));
		checked(passed, owner);
		SurveyApiTestSupport.ok(createTarget(passed.leadId(), null));
		available(passed.leadId(), passed.spaceIds(), "VACANT");
		String propertyId = completed(passed.leadId()).path("propertyId").asString();
		String unit = blockOk(sale, passed.leadId()).path("readiness").path("units").path(0).path("unitId").asString();
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("leadId", passed.leadId());
		body.put("unitId", unit);
		body.put("transactionType", "LONG_TERM_RENT");
		body.put("startDate", "2027-01-01");
		body.put("endDate", "2027-12-31");
		Result answer = api.post(sale, AGREEMENTS, body);
		assertEquals(201, answer.status(), answer.rawBody());
		String id = answer.body().path("agreementId").asString();
		created.add(id);
		Map<String, Object> draft = AgreementFeePolicyApiPostgresTest.complete(rowVersion(id));
		draft.put("startDate", today().toString());
		draft.put("endDate", today().plusMonths(6).toString());
		Result saved = api.put(sale, AGREEMENTS + "/" + id + "/draft", draft);
		assertEquals(204, saved.status(), saved.rawBody());
		return new Chain(passed.leadId(), owner, propertyId, unit, id);
	}

	private Chain drafted() throws Exception {
		return drafted(newOwner());
	}

	/** {@link #drafted} locked for signing by the Sale: version 1 AWAITING_OWNER, locked at the JVM's now. */
	private Chain locked(TestUser owner) throws Exception {
		Chain chain = drafted(owner);
		send(chain.agreementId());
		return chain;
	}

	private Chain locked() throws Exception {
		return locked(newOwner());
	}

	/** {@link #locked()} with its signed paper recorded by the Sale: version 1 awaits activation on the paper basis. */
	private Chain recorded() throws Exception {
		Chain chain = locked();
		Result answer = record(sale, List.of(item(chain)));
		assertEquals(204, answer.status(), answer.rawBody());
		return chain;
	}

	private void send(String agreementId) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("expectedDataVersion", rowVersion(agreementId));
		Result answer = api.post(sale, AGREEMENTS + "/" + agreementId + "/draft/submission", body);
		assertEquals(204, answer.status(), answer.rawBody());
	}

	private void openDraft(String agreementId) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("expectedDataVersion", rowVersion(agreementId));
		Result answer = api.post(sale, AGREEMENTS + "/" + agreementId + "/draft", body);
		assertEquals(204, answer.status(), answer.rawBody());
	}

	/** The landlord confirms version 1 online: the old path, open in the test profile (E05-S11 spec S11-D16). */
	private void confirmOnline(Chain chain) throws Exception {
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("agreementId", chain.agreementId());
		item.put("versionNo", 1);
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("currentPassword", passwordOf(chain.owner()));
		body.put("statementVersion", AgreementStatement.VERSION);
		body.put("versions", List.of(item));
		Result answer = api.post(chain.owner(), ME + "/confirmations", body);
		assertEquals(204, answer.status(), answer.rawBody());
	}

	/** Moves version 1's lock back so that it was {@code ago} before the JVM's now, as an earlier lock stored it. */
	private Instant sentAgo(String agreementId, Duration ago) {
		Instant sent = now().minus(ago);
		jdbc.update("update brokerage_agreement_versions set sent_at = ? where agreement_id = ? and version_no = 1",
				Timestamp.from(sent), agreementId);
		return sent;
	}

	/** Moves version 1's lock and its paper record back together so that the record was {@code ago} before now. */
	private Instant recordedAgo(String agreementId, Duration ago) {
		Map<String, Object> version = versionRow(agreementId, 1);
		Instant at = now().minus(ago);
		Duration back = Duration.between(at, instant(version.get("paper_recorded_at")));
		Instant sent = instant(version.get("sent_at")).minus(back);
		jdbc.update("update brokerage_agreement_versions set sent_at = ?, paper_recorded_at = ? where agreement_id = ?"
				+ " and version_no = 1", Timestamp.from(sent), Timestamp.from(at), agreementId);
		return at;
	}

	// ==================== HTTP ====================

	/** The signed document of these tests: signed today, its number sent with spaces around it. */
	private static Map<String, Object> document(String type) {
		Map<String, Object> document = new LinkedHashMap<>();
		document.put("type", type);
		document.put("number", "  " + NUMBER + " ");
		document.put("signedOn", today().toString());
		document.put("ownerSignatoryName", OWNER_NAME);
		document.put("sunvibeSignatoryName", NAME);
		document.put("sunvibeSignatoryTitle", TITLE);
		return document;
	}

	private static Map<String, Object> item(Object agreementId, Object versionNo, Object dataVersion) {
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("agreementId", agreementId);
		item.put("versionNo", versionNo);
		item.put("expectedDataVersion", dataVersion);
		return item;
	}

	/** Version 1 of the chain's agreement at its current data version. */
	private Map<String, Object> item(Chain chain) {
		return item(chain.agreementId(), 1, rowVersion(chain.agreementId()));
	}

	private Result record(TestUser caller, Object statement, Object document, Object versions) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("statementVersion", statement);
		body.put("document", document);
		body.put("versions", versions);
		return api.post(caller, PAPER_RECORDS, body);
	}

	/** The current recording statement and the contract of these tests. */
	private Result record(TestUser caller, List<Map<String, Object>> versions) throws Exception {
		return record(caller, RecordingStatement.VERSION, document("CONTRACT"), versions);
	}

	private Result notSigned(TestUser caller, String agreementId, long dataVersion, int versionNo, Object reason)
			throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("expectedDataVersion", dataVersion);
		body.put("versionNo", versionNo);
		if (reason != ABSENT) {
			body.put("reason", reason);
		}
		return api.post(caller, AGREEMENTS + "/" + agreementId + "/owner-refusal", body);
	}

	/** Version 1 of the chain's agreement at its current data version. */
	private Result notSigned(TestUser caller, Chain chain, Object reason) throws Exception {
		return notSigned(caller, chain.agreementId(), rowVersion(chain.agreementId()), 1, reason);
	}

	/** The paper body of the activation (E05-S11 spec 4.3): the manager called the owner at {@code calledAt}. */
	private Result activateOnPaper(String agreementId, long dataVersion, Instant calledAt) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("expectedDataVersion", dataVersion);
		body.put("versionNo", 1);
		body.put("statementVersion", PaperActivationStatement.VERSION);
		body.put("ownerCalledAt", calledAt.toString());
		return api.post(manager, AGREEMENTS + "/" + agreementId + "/activation", body);
	}

	private JsonNode detail(TestUser caller, String agreementId) throws Exception {
		Result answer = api.get(caller, AGREEMENTS + "/" + agreementId);
		assertEquals(200, answer.status(), answer.rawBody());
		return answer.body();
	}

	// ==================== reading rows ====================

	private Map<String, Object> versionRow(String agreementId, int versionNo) {
		return jdbc.queryForMap("select * from brokerage_agreement_versions where agreement_id = ? and version_no = ?",
				agreementId, versionNo);
	}

	private Map<String, Object> agreementRow(String agreementId) {
		return jdbc.queryForMap("select * from brokerage_agreements where id = ?", agreementId);
	}

	private long rowVersion(String agreementId) {
		return jdbc.queryForObject("select version from brokerage_agreements where id = ?", Long.class, agreementId);
	}

	/** The agreement's history as "event version actor time", oldest first. */
	private List<String> events(String agreementId) {
		List<String> events = new ArrayList<>();
		jdbc.query("select event_type, version_no, actor_user_id, occurred_at from brokerage_agreement_events where"
				+ " agreement_id = ? order by id", row -> {
					events.add(row.getString("event_type") + " " + row.getInt("version_no") + " "
							+ (row.getString("actor_user_id") == null ? "-" : row.getString("actor_user_id")) + " "
							+ row.getTimestamp("occurred_at").toInstant());
				}, agreementId);
		return events;
	}

	private long eventsOf(String agreementId, String type) {
		return events(agreementId).stream().filter(event -> event.startsWith(type + " ")).count();
	}

	private int notices(TestUser owner) {
		return count("select count(*) from auth_email_notifications where user_id = ?", owner.userId());
	}

	private int outboxRows(String unitId) {
		return count("select count(*) from outbox_events where aggregate_id = ?", unitId);
	}

	private String fullName(TestUser user) {
		return jdbc.queryForObject("select full_name from users where id = ?", String.class, user.userId());
	}

	/** Everything a refused command must leave as it was: no version, agreement, history, outbox or notice row. */
	private record Written(Map<String, Object> agreement, List<Map<String, Object>> versions, List<String> events,
			int notices, int outbox) {
	}

	private Written written(Chain chain) {
		return new Written(agreementRow(chain.agreementId()), jdbc.queryForList("select * from"
				+ " brokerage_agreement_versions where agreement_id = ? order by version_no", chain.agreementId()),
				events(chain.agreementId()), notices(chain.owner()), outboxRows(chain.unitId()));
	}

	private static void assertError(Result answer, int status, String code, String errors) {
		assertEquals(status, answer.status(), answer.rawBody());
		assertEquals(code, answer.body().path("code").asString(), answer.rawBody());
		assertEquals(errors, answer.body().path("errors").toString(), answer.rawBody());
	}

	private static void assertNotFound(Result answer) {
		assertError(answer, 404, "NOT_FOUND", "[]");
		assertEquals("The resource was not found.", answer.body().path("message").asString(), answer.rawBody());
	}

	/** A 400 VALIDATION_FAILED with the one entry of this field, without accepted values, quoting no value. */
	private static void assertField(Result answer, String field, Object valueOrNull) {
		assertError(answer, 400, "VALIDATION_FAILED", "[{\"field\":\"" + field + "\",\"message\":\"" + FIELD_MESSAGE
				+ "\"}]");
		if (valueOrNull instanceof String value && value.strip().length() > 1) {
			assertFalse(answer.rawBody().contains(value.strip()), answer.rawBody());
		}
	}

	/** The entries of AGREEMENT_NOT_AWAITING_PAPER_RECORD on these items. */
	private static String notAwaiting(int... indexes) {
		List<String> entries = new ArrayList<>();
		for (int index : indexes) {
			entries.add("{\"field\":\"versions[" + index + "]\",\"message\":\"" + NOT_AWAITING + "\"}");
		}
		return "[" + String.join(",", entries) + "]";
	}

	private static List<String> sortedKeys(JsonNode node) {
		TreeSet<String> keys = new TreeSet<>();
		node.properties().forEach(entry -> keys.add(entry.getKey()));
		return List.copyOf(keys);
	}

	private static Instant instant(Object value) {
		return ((Timestamp) value).toInstant();
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	// ==================== PR-1, PR-2: the record and its shape ====================

	/**
	 * PR-1 (US-2 AC-1, AC-2; BR-10, BR-17): the assignee records the signed paper within the 7 days; the version awaits
	 * activation with the whole record, one history row, no outbox or notice row; the detail answers the record without
	 * a user id and activateBy 14 days after the record.
	 */
	@Test
	void record_signedWithinSevenDays_awaitingActivationWithRecord() throws Exception {
		Chain chain = locked();
		long before = rowVersion(chain.agreementId());
		int notices = notices(chain.owner());
		Instant from = now();

		Result answer = record(sale, List.of(item(chain)));

		assertEquals(204, answer.status(), answer.rawBody());
		Instant to = now();
		Map<String, Object> version = versionRow(chain.agreementId(), 1);
		assertEquals("OWNER_CONFIRMED", version.get("status"));
		assertEquals("SIGNED", version.get("paper_outcome"));
		assertEquals(sale.userId(), version.get("paper_recorded_by"));
		Instant recordedAt = instant(version.get("paper_recorded_at"));
		assertFalse(recordedAt.isBefore(from) || recordedAt.isAfter(to), recordedAt.toString());
		assertEquals(RecordingStatement.VERSION, version.get("paper_statement_version"));
		assertEquals("CONTRACT", version.get("paper_document_type"));
		assertEquals(NUMBER, version.get("paper_document_number"));
		assertEquals(Date.valueOf(today()), version.get("paper_signed_on"));
		assertEquals(OWNER_NAME, version.get("paper_owner_signatory_name"));
		assertEquals(NAME, version.get("paper_sunvibe_signatory_name"));
		assertEquals(TITLE, version.get("paper_sunvibe_signatory_title"));
		assertNull(version.get("paper_not_signed_reason"));
		assertNull(version.get("owner_answer"));
		assertNull(version.get("activation_decision"));
		Map<String, Object> agreement = agreementRow(chain.agreementId());
		assertEquals("AWAITING_CONFIRMATION", agreement.get("status"));
		assertEquals(before + 1, agreement.get("version"));
		assertEquals("PAPER_RECORDED 1 " + sale.userId() + " " + recordedAt, events(chain.agreementId()).getLast());
		assertEquals(1, eventsOf(chain.agreementId(), "PAPER_RECORDED"));
		assertEquals(notices, notices(chain.owner()));
		assertEquals(0, outboxRows(chain.unitId()));

		JsonNode read = detail(manager, chain.agreementId()).path("versions").path(0);
		assertEquals("OWNER_CONFIRMED", read.path("status").asString());
		JsonNode paper = read.path("paperRecord");
		assertEquals(RECORD_KEYS, sortedKeys(paper), paper.toString());
		assertEquals("SIGNED", paper.path("outcome").asString());
		assertEquals(recordedAt, Instant.parse(paper.path("recordedAt").asString()));
		assertEquals("CONTRACT", paper.path("documentType").asString());
		assertEquals(NUMBER, paper.path("documentNumber").asString());
		assertEquals(today().toString(), paper.path("signedOn").asString());
		assertEquals(OWNER_NAME, paper.path("ownerSignatoryName").asString());
		assertEquals(NAME, paper.path("sunvibeSignatoryName").asString());
		assertEquals(TITLE, paper.path("sunvibeSignatoryTitle").asString());
		assertTrue(paper.path("notSignedReason").isNull(), paper.toString());
		assertFalse(paper.toString().contains(sale.userId()), paper.toString());
		assertEquals(recordedAt.plus(FOURTEEN_DAYS), Instant.parse(read.path("activateBy").asString()));
		assertTrue(read.path("activation").isNull(), read.toString());
	}

	/**
	 * PR-2 (US-2 AC-1; E05-S11 spec S11-D3, S11-D4, section 4.1): every bound of the request, one request each, answers
	 * 400 with its one entry, quotes no value and writes nothing.
	 */
	@Test
	void record_shapeErrors_400NothingWritten() throws Exception {
		Chain chain = locked();
		Written before = written(chain);
		long dataVersion = rowVersion(chain.agreementId());
		List<Map<String, Object>> one = List.of(item(chain));
		String current = RecordingStatement.VERSION;

		for (Object statement : Arrays.asList(null, "", "s".repeat(41))) {
			assertField(record(sale, statement, document("CONTRACT"), one), "statementVersion", statement);
		}
		assertField(record(sale, current, null, one), "document", null);
		Map<String, Integer> bounds = new LinkedHashMap<>();
		bounds.put("number", 50);
		bounds.put("ownerSignatoryName", 100);
		bounds.put("sunvibeSignatoryName", 100);
		bounds.put("sunvibeSignatoryTitle", 100);
		for (Map.Entry<String, Integer> bound : bounds.entrySet()) {
			for (Object value : Arrays.asList(null, "", "   ", "Q".repeat(bound.getValue() + 1), "A\u0000B", "A\u202EB")) {
				Map<String, Object> document = document("CONTRACT");
				document.put(bound.getKey(), value);
				assertField(record(sale, current, document, one), "document." + bound.getKey(), value);
			}
		}
		for (Object signedOn : Arrays.asList(null, today().plusDays(1).toString(), "1999-12-31")) {
			Map<String, Object> document = document("CONTRACT");
			document.put("signedOn", signedOn);
			assertField(record(sale, current, document, one), "document.signedOn", signedOn);
		}
		for (Object type : Arrays.asList(null, "LEASE")) {
			Map<String, Object> document = document("CONTRACT");
			document.put("type", type);
			assertError(record(sale, current, document, one), 400, "VALIDATION_FAILED", "[{\"field\":\"document.type\","
					+ "\"message\":\"" + FIELD_MESSAGE + "\",\"allowedValues\":[\"CONTRACT\",\"ANNEX\"]}]");
		}
		// an annex amends a signed contract, so it is never the paper of version 1
		assertField(record(sale, current, document("ANNEX"), one), "document.type", null);
		// the request's own bound answers before the converter reads the type: the domain's length rule would answer
		// the same entry, but only after the type's
		Map<String, Object> longNumber = document("LEASE");
		longNumber.put("number", "N".repeat(51));
		assertField(record(sale, current, longNumber, one), "document.number", "N".repeat(51));

		for (Object versions : Arrays.asList(null, List.of(), Collections.nCopies(21, item(chain)))) {
			assertField(record(sale, current, document("CONTRACT"), versions), "versions", null);
		}
		assertField(record(sale, current, document("CONTRACT"), List.of(item(chain), item(chain))),
				"versions[1].agreementId", null);
		for (Object agreementId : Arrays.asList(null, "", "A".repeat(27))) {
			assertField(record(sale, current, document("CONTRACT"), List.of(item(agreementId, 1, dataVersion))),
					"versions[0].agreementId", agreementId);
		}
		for (Object versionNo : Arrays.asList(null, 0, 10001)) {
			assertField(record(sale, current, document("CONTRACT"),
					List.of(item(chain.agreementId(), versionNo, dataVersion))), "versions[0].versionNo", null);
		}
		for (Object badVersion : Arrays.asList(null, -1)) {
			assertField(record(sale, current, document("CONTRACT"), List.of(item(chain.agreementId(), 1, badVersion))),
					"versions[0].expectedDataVersion", null);
		}
		assertEquals(before, written(chain));
	}

	// ==================== PR-3: who records ====================

	/**
	 * PR-3 (BR-16, E-10; section 4.1): no token 401; a CUSTOMER and the owner 403 FORBIDDEN; staff who see the lead
	 * but do not hold it 403 AGREEMENT_ASSIGNEE_ONLY; a Sale who may not see it and an unknown id one 404 body; nothing
	 * written.
	 */
	@Test
	void record_rolesAndVisibility_401403404() throws Exception {
		Chain chain = locked();
		TestUser customer = survey.user("Paper Customer", "CUSTOMER");
		Written before = written(chain);

		Result anonymous = record(null, List.of(item(chain)));
		assertEquals(401, anonymous.status(), anonymous.rawBody());
		assertEquals("UNAUTHORIZED", anonymous.body().path("code").asString(), anonymous.rawBody());
		for (TestUser caller : List.of(customer, chain.owner())) {
			assertError(record(caller, List.of(item(chain))), 403, "FORBIDDEN", "[]");
		}
		for (TestUser caller : List.of(manager, leader, admin)) {
			assertError(record(caller, List.of(item(chain))), 403, "AGREEMENT_ASSIGNEE_ONLY", "[]");
		}
		assertNotFound(record(otherSale, List.of(item(chain))));
		assertNotFound(record(sale, List.of(item(UNKNOWN, 1, 0))));
		assertNotFound(record(sale, List.of(item("not-an-agreement-id", 1, 0))));
		assertEquals(before, written(chain));
	}

	/** PR-3 (the IDOR case): an item on another Sale's lead answers 404 for the whole batch, in either order. */
	@Test
	void record_otherSalesLeadInBatch_404ForAll() throws Exception {
		Chain own = locked();
		Chain others = locked();
		fixture.checklists().reassign(leader, others.leadId(), otherSale);
		// the hidden lead is locked after the visible one (lead-id order), so it is not the batch's first lead
		assertTrue(own.leadId().compareTo(others.leadId()) < 0, own.leadId() + " " + others.leadId());
		Written ownBefore = written(own);
		Written othersBefore = written(others);

		assertNotFound(record(sale, List.of(item(own), item(others))));
		assertNotFound(record(sale, List.of(item(others), item(own))));
		assertNotFound(record(otherSale, List.of(item(others), item(own))));

		assertEquals(ownBefore, written(own));
		assertEquals(othersBefore, written(others));
	}

	/**
	 * PR-3 (BR-16, E-10): after a reassignment the former assignee, a leader who still sees the lead, is refused 403 and
	 * the first Sale, who no longer sees it, 404; the new assignee records.
	 */
	@Test
	void record_afterReassignment_formerRefusedNewRecords() throws Exception {
		Chain chain = locked();
		fixture.checklists().reassign(leader, chain.leadId(), leader);
		fixture.checklists().reassign(leader, chain.leadId(), otherSale);
		Written before = written(chain);

		assertError(record(leader, List.of(item(chain))), 403, "AGREEMENT_ASSIGNEE_ONLY", "[]");
		assertNotFound(record(sale, List.of(item(chain))));
		assertEquals(before, written(chain));

		Result answer = record(otherSale, List.of(item(chain)));

		assertEquals(204, answer.status(), answer.rawBody());
		assertEquals(otherSale.userId(), versionRow(chain.agreementId(), 1).get("paper_recorded_by"));
		assertEquals("OWNER_CONFIRMED", versionRow(chain.agreementId(), 1).get("status"));
	}

	// ==================== PR-4 to PR-10: the refusals and the batch ====================

	/**
	 * PR-4 (US-2 AC-1 "trong 7 ngày", AC-3): a draft, an already recorded version, a version the landlord confirmed online
	 * and a version past its 7 days (not stored yet) answer 409 with their items; nothing written, the last not stored.
	 */
	@Test
	void record_notAwaiting_409WithEntries() throws Exception {
		Chain awaiting = locked();
		Chain draft = drafted();
		Chain recorded = recorded();
		Chain online = locked();
		confirmOnline(online);
		Chain past = locked();
		sentAgo(past.agreementId(), SEVEN_DAYS.plusSeconds(1));
		List<Chain> all = List.of(awaiting, draft, recorded, online, past);
		List<Written> before = new ArrayList<>();
		for (Chain chain : all) {
			before.add(written(chain));
		}

		assertError(record(sale, List.of(item(awaiting), item(draft), item(recorded), item(online), item(past))), 409,
				"AGREEMENT_NOT_AWAITING_PAPER_RECORD", notAwaiting(1, 2, 3, 4));
		for (Chain chain : List.of(draft, recorded, online, past)) {
			assertError(record(sale, List.of(item(chain))), 409, "AGREEMENT_NOT_AWAITING_PAPER_RECORD", notAwaiting(0));
		}
		assertError(record(sale, List.of(item(awaiting.agreementId(), 2, rowVersion(awaiting.agreementId())))), 409,
				"AGREEMENT_NOT_AWAITING_PAPER_RECORD", notAwaiting(0));

		for (int index = 0; index < all.size(); index++) {
			assertEquals(before.get(index), written(all.get(index)), "item " + index);
		}
		assertEquals("AWAITING_OWNER", versionRow(past.agreementId(), 1).get("status"));
	}

	/** PR-5 (BR-5): a data version other than the one read answers 409 on that item; nothing written for either. */
	@Test
	void record_staleDataVersion_409Entry() throws Exception {
		TestUser owner = newOwner();
		Chain first = locked(owner);
		Chain second = locked(owner);
		Written firstBefore = written(first);
		Written secondBefore = written(second);

		assertError(record(sale, List.of(item(first), item(second.agreementId(), 1, rowVersion(second.agreementId())
				+ 1))), 409, "CONCURRENT_MODIFICATION", "[{\"field\":\"versions[1].expectedDataVersion\",\"message\":\""
				+ STALE + "\"}]");
		assertError(record(sale, List.of(item(first.agreementId(), 1, rowVersion(first.agreementId()) - 1))), 409,
				"CONCURRENT_MODIFICATION", "[{\"field\":\"versions[0].expectedDataVersion\",\"message\":\"" + STALE
						+ "\"}]");

		assertEquals(firstBefore, written(first));
		assertEquals(secondBefore, written(second));
	}

	/** PR-6 (US-2 AC-1): a statement other than the recording statement the server holds answers 409; nothing written. */
	@Test
	void record_oldStatement_409() throws Exception {
		Chain chain = locked();
		Written before = written(chain);

		for (String statement : List.of("brokerage-paper-record-2026-11", AgreementStatement.VERSION,
				PaperActivationStatement.VERSION)) {
			assertError(record(sale, statement, document("CONTRACT"), List.of(item(chain))), 409,
					"AGREEMENT_STATEMENT_OUTDATED", "[]");
		}

		assertEquals(before, written(chain));
	}

	/**
	 * PR-7 (US-2 AC-5, E-2): a basis that no longer allows an agreement answers 409 with each item's groups, items
	 * ascending; nothing written.
	 */
	@Test
	void record_notEligible_409ReasonGroups() throws Exception {
		TestUser owner = newOwner();
		Chain held = locked(owner);
		Chain coOwned = locked(owner);
		hold(held.leadId());
		jdbc.update("insert into property_ownerships (id, property_id, user_id, relation_type, verification_state,"
				+ " valid_from, created_at) values (?, ?, ?, 'CO_OWNER', 'UNVERIFIED', ?, ?)", ids.generateId(),
				coOwned.propertyId(), ids.generateId(), Date.valueOf("2026-01-01"), Timestamp.from(now()));
		Written heldBefore = written(held);
		Written coOwnedBefore = written(coOwned);

		assertError(record(sale, List.of(item(coOwned), item(held))), 409, "AGREEMENT_NOT_ELIGIBLE",
				"[{\"field\":\"versions[0].reasonGroups.OWNER\",\"message\":\"" + GROUP_MESSAGE + "\"},"
						+ "{\"field\":\"versions[1].reasonGroups.BASIS\",\"message\":\"" + GROUP_MESSAGE + "\"}]");

		assertEquals(heldBefore, written(held));
		assertEquals(coOwnedBefore, written(coOwned));
	}

	/**
	 * PR-8 (US-2 AC-4): two versions of two units of one landlord, one request: with one item refused nothing is
	 * written for either; then both are recorded with the same document, one history row each.
	 */
	@Test
	void record_twoUnitsOneOwner_bothRecordedOrNeither() throws Exception {
		TestUser owner = newOwner();
		Chain first = locked(owner);
		Chain second = locked(owner);
		Written firstBefore = written(first);
		Written secondBefore = written(second);

		assertEquals(409, record(sale, List.of(item(first), item(second.agreementId(), 1,
				rowVersion(second.agreementId()) + 1))).status());
		assertError(record(sale, List.of(item(first), item(second.agreementId(), 2, rowVersion(second.agreementId())))),
				409, "AGREEMENT_NOT_AWAITING_PAPER_RECORD", notAwaiting(1));
		assertEquals(firstBefore, written(first));
		assertEquals(secondBefore, written(second));

		Result answer = record(sale, List.of(item(second), item(first)));

		assertEquals(204, answer.status(), answer.rawBody());
		List<String> paperColumns = List.of("status", "paper_outcome", "paper_recorded_by", "paper_recorded_at",
				"paper_statement_version", "paper_document_type", "paper_document_number", "paper_signed_on",
				"paper_owner_signatory_name", "paper_sunvibe_signatory_name", "paper_sunvibe_signatory_title");
		Map<String, Object> firstVersion = versionRow(first.agreementId(), 1);
		Map<String, Object> secondVersion = versionRow(second.agreementId(), 1);
		for (String column : paperColumns) {
			assertEquals(firstVersion.get(column), secondVersion.get(column), column);
		}
		assertEquals("OWNER_CONFIRMED", firstVersion.get("status"));
		assertEquals(NUMBER, firstVersion.get("paper_document_number"));
		for (Chain chain : List.of(first, second)) {
			assertEquals(1, eventsOf(chain.agreementId(), "PAPER_RECORDED"), chain.agreementId());
			assertEquals("AWAITING_CONFIRMATION", agreementRow(chain.agreementId()).get("status"));
		}
	}

	/** PR-9 (US-2 AC-4): one document covers one landlord's units only; nothing written; each alone records. */
	@Test
	void record_twoOwners_409OwnersDiffer() throws Exception {
		Chain first = locked();
		Chain second = locked();
		Written firstBefore = written(first);
		Written secondBefore = written(second);

		assertError(record(sale, List.of(item(first), item(second))), 409, "AGREEMENT_PAPER_OWNERS_DIFFER", "[]");

		assertEquals(firstBefore, written(first));
		assertEquals(secondBefore, written(second));
		assertEquals(204, record(sale, List.of(item(first))).status());
		assertEquals(204, record(sale, List.of(item(second))).status());
	}

	/**
	 * PR-10 (BR-10's last bullet): a version locked six days and 23 hours ago, as one locked before this slice, records
	 * within its running 7 days, and its 14 days of activation run from the record.
	 */
	@Test
	void record_lockedSixDaysAgo_recordedWithinSevenDays() throws Exception {
		Chain chain = locked();
		Instant sent = sentAgo(chain.agreementId(), Duration.ofDays(6).plusHours(23));
		JsonNode awaiting = detail(sale, chain.agreementId()).path("versions").path(0);
		assertEquals(sent.plus(SEVEN_DAYS), Instant.parse(awaiting.path("answerBy").asString()));

		Result answer = record(sale, List.of(item(chain)));

		assertEquals(204, answer.status(), answer.rawBody());
		Map<String, Object> version = versionRow(chain.agreementId(), 1);
		assertEquals("OWNER_CONFIRMED", version.get("status"));
		assertEquals("SIGNED", version.get("paper_outcome"));
		Instant recordedAt = instant(version.get("paper_recorded_at"));
		assertEquals(recordedAt.plus(FOURTEEN_DAYS), Instant.parse(detail(manager, chain.agreementId())
				.path("versions").path(0).path("activateBy").asString()));
	}

	// ==================== NS-1 to NS-3: the owner did not sign ====================

	/**
	 * NS-1 (US-2 AC-3, E-6): the assignee records that the owner did not sign, with a trimmed reason or none; the
	 * agreement drafts again with one history row, and the Sale opens version 2, locks it and records its annex.
	 */
	@Test
	void notSigned_withOrWithoutReason_draftingThenNewDraft() throws Exception {
		Chain chain = locked();
		long before = rowVersion(chain.agreementId());
		int notices = notices(chain.owner());
		Instant from = now();

		Result answer = notSigned(sale, chain, "  " + REASON + "  ");

		assertEquals(204, answer.status(), answer.rawBody());
		Map<String, Object> version = versionRow(chain.agreementId(), 1);
		assertEquals("OWNER_REJECTED", version.get("status"));
		assertEquals("NOT_SIGNED", version.get("paper_outcome"));
		assertEquals(sale.userId(), version.get("paper_recorded_by"));
		Instant recordedAt = instant(version.get("paper_recorded_at"));
		assertFalse(recordedAt.isBefore(from), recordedAt.toString());
		assertEquals(REASON, version.get("paper_not_signed_reason"));
		for (String column : List.of("paper_statement_version", "paper_document_type", "paper_document_number",
				"paper_signed_on", "paper_owner_signatory_name", "owner_answer", "owner_rejection_reason")) {
			assertNull(version.get(column), column);
		}
		assertEquals("DRAFTING", agreementRow(chain.agreementId()).get("status"));
		assertEquals(before + 1, agreementRow(chain.agreementId()).get("version"));
		assertEquals("OWNER_NOT_SIGNED 1 " + sale.userId() + " " + recordedAt, events(chain.agreementId()).getLast());
		assertEquals(1, eventsOf(chain.agreementId(), "OWNER_NOT_SIGNED"));
		assertEquals(notices, notices(chain.owner()));
		assertEquals(0, outboxRows(chain.unitId()));
		JsonNode read = detail(manager, chain.agreementId()).path("versions").path(0);
		assertEquals("NOT_SIGNED", read.path("paperRecord").path("outcome").asString());
		assertEquals(REASON, read.path("paperRecord").path("notSignedReason").asString());
		assertTrue(read.path("paperRecord").path("documentNumber").isNull(), read.toString());
		assertTrue(read.path("activateBy").isNull(), read.toString());

		openDraft(chain.agreementId());
		assertEquals("DRAFT", versionRow(chain.agreementId(), 2).get("status"));
		send(chain.agreementId());
		Result annex = record(sale, RecordingStatement.VERSION, document("ANNEX"),
				List.of(item(chain.agreementId(), 2, rowVersion(chain.agreementId()))));
		assertEquals(204, annex.status(), annex.rawBody());
		assertEquals("ANNEX", versionRow(chain.agreementId(), 2).get("paper_document_type"));
		assertEquals("OWNER_CONFIRMED", versionRow(chain.agreementId(), 2).get("status"));

		for (Object none : Arrays.asList(ABSENT, null, "   ")) {
			Chain without = locked();
			Result refused = notSigned(sale, without, none);
			assertEquals(204, refused.status(), refused.rawBody());
			Map<String, Object> stored = versionRow(without.agreementId(), 1);
			assertEquals("NOT_SIGNED", stored.get("paper_outcome"));
			assertNull(stored.get("paper_not_signed_reason"), String.valueOf(none));
		}
	}

	/**
	 * NS-2 (BR-5, BR-10, BR-17): a reason too long or hiding text answers 400 on reason; a version not awaiting its record
	 * 409; a stale data version 409; a leader who is not the assignee 403; nothing written.
	 */
	@Test
	void notSigned_refusals_nothingWritten() throws Exception {
		Chain chain = locked();
		Chain draft = drafted();
		Chain recorded = recorded();
		List<Chain> all = List.of(chain, draft, recorded);
		List<Written> before = new ArrayList<>();
		for (Chain each : all) {
			before.add(written(each));
		}
		long dataVersion = rowVersion(chain.agreementId());

		for (String reason : List.of("r".repeat(501), "Owner\u202Eabroad", "Owner\u0000abroad")) {
			assertField(notSigned(sale, chain, reason), "reason", reason);
		}
		assertField(notSigned(sale, chain.agreementId(), dataVersion, 0, ABSENT), "versionNo", null);
		assertError(notSigned(sale, draft, ABSENT), 409, "AGREEMENT_NOT_AWAITING_PAPER_RECORD", "[]");
		assertError(notSigned(sale, recorded, REASON), 409, "AGREEMENT_NOT_AWAITING_PAPER_RECORD", "[]");
		assertError(notSigned(sale, chain.agreementId(), dataVersion, 2, ABSENT), 409,
				"AGREEMENT_NOT_AWAITING_PAPER_RECORD", "[]");
		for (long stale : List.of(dataVersion + 1, dataVersion - 1)) {
			assertError(notSigned(sale, chain.agreementId(), stale, 1, REASON), 409, "CONCURRENT_MODIFICATION",
					"[{\"field\":\"expectedDataVersion\",\"message\":\"" + STALE + "\"}]");
		}
		assertError(notSigned(leader, chain, REASON), 403, "AGREEMENT_ASSIGNEE_ONLY", "[]");

		for (int index = 0; index < all.size(); index++) {
			assertEquals(before.get(index), written(all.get(index)), "chain " + index);
		}
	}

	/** NS-2 with PR-3's cases (E05-S11 plan S11-P14): 401, 403 FORBIDDEN, 403 AGREEMENT_ASSIGNEE_ONLY, one 404 body. */
	@Test
	void notSigned_rolesAndVisibility_401403404() throws Exception {
		Chain chain = locked();
		TestUser customer = survey.user("Paper Refusal Customer", "CUSTOMER");
		Written before = written(chain);

		Result anonymous = notSigned(null, chain, REASON);
		assertEquals(401, anonymous.status(), anonymous.rawBody());
		assertEquals("UNAUTHORIZED", anonymous.body().path("code").asString(), anonymous.rawBody());
		for (TestUser caller : List.of(customer, chain.owner())) {
			assertError(notSigned(caller, chain, REASON), 403, "FORBIDDEN", "[]");
		}
		for (TestUser caller : List.of(manager, leader)) {
			assertError(notSigned(caller, chain, REASON), 403, "AGREEMENT_ASSIGNEE_ONLY", "[]");
		}
		assertNotFound(notSigned(otherSale, chain, REASON));
		assertNotFound(notSigned(sale, UNKNOWN, 0, 1, REASON));
		assertNotFound(notSigned(sale, "not-an-agreement-id", 0, 1, REASON));
		assertEquals(before, written(chain));
	}

	/** NS-2 with PR-3's reassignment case (BR-16, E-10): the former assignee 403, nothing written; the new one records. */
	@Test
	void notSigned_afterReassignment_formerRefusedNewRecords() throws Exception {
		Chain chain = locked();
		fixture.checklists().reassign(leader, chain.leadId(), leader);
		fixture.checklists().reassign(leader, chain.leadId(), otherSale);
		Written before = written(chain);

		assertError(notSigned(leader, chain, REASON), 403, "AGREEMENT_ASSIGNEE_ONLY", "[]");
		assertEquals(before, written(chain));

		Result answer = notSigned(otherSale, chain, REASON);

		assertEquals(204, answer.status(), answer.rawBody());
		assertEquals("OWNER_REJECTED", versionRow(chain.agreementId(), 1).get("status"));
		assertEquals(otherSale.userId(), versionRow(chain.agreementId(), 1).get("paper_recorded_by"));
	}

	/**
	 * NS-3 (US-2 AC-3, BR-10): a lock without a record within its 7 days is stored LAPSED at answerBy by the lapse store;
	 * the record and the not-signed record then answer 409 and write nothing.
	 */
	@Test
	void record_lapsedLock_409NotAwaiting() throws Exception {
		Chain chain = locked();
		Instant sent = sentAgo(chain.agreementId(), SEVEN_DAYS.plusSeconds(1));

		commands.storeDueLapses();

		assertEquals("LAPSED", versionRow(chain.agreementId(), 1).get("status"));
		assertEquals("DRAFTING", agreementRow(chain.agreementId()).get("status"));
		assertEquals("VERSION_LAPSED 1 - " + sent.plus(SEVEN_DAYS), events(chain.agreementId()).getLast());
		Written before = written(chain);
		assertError(record(sale, List.of(item(chain))), 409, "AGREEMENT_NOT_AWAITING_PAPER_RECORD", notAwaiting(0));
		assertError(notSigned(sale, chain, REASON), 409, "AGREEMENT_NOT_AWAITING_PAPER_RECORD", "[]");
		assertEquals(before, written(chain));
	}

	// ==================== HI-1, AV-7, DT-1 ====================

	/** HI-1 (BR-17, S11-D11): the history answers both codes with the Sale as STAFF and nothing of the record. */
	@Test
	void history_paperCodes_staffActorNoDetail() throws Exception {
		Chain signed = recorded();
		Chain refused = locked();
		assertEquals(204, notSigned(sale, refused, REASON).status());
		String bySale = fullName(sale);

		Result signedHistory = api.get(manager, AGREEMENTS + "/" + signed.agreementId() + "/history");
		Result refusedHistory = api.get(manager, AGREEMENTS + "/" + refused.agreementId() + "/history");

		for (Result history : List.of(signedHistory, refusedHistory)) {
			assertEquals(200, history.status(), history.rawBody());
			history.body().path("entries").forEach(entry -> assertEquals(List.of("actorName", "actorType",
					"occurredAt", "type", "versionNo"), sortedKeys(entry), entry.toString()));
			for (String secret : List.of(NUMBER, OWNER_NAME, NAME, TITLE, REASON, sale.userId())) {
				assertFalse(history.rawBody().contains(secret), secret);
			}
		}
		assertEquals("PAPER_RECORDED 1 STAFF " + bySale, entry(signedHistory.body().path("entries").path(0)));
		assertEquals("VERSION_SENT 1 STAFF " + bySale, entry(signedHistory.body().path("entries").path(1)));
		assertEquals("OWNER_NOT_SIGNED 1 STAFF " + bySale, entry(refusedHistory.body().path("entries").path(0)));
	}

	private static String entry(JsonNode entry) {
		return entry.path("type").asString() + " " + entry.path("versionNo").asInt() + " "
				+ entry.path("actorType").asString() + " " + entry.path("actorName").asString();
	}

	/**
	 * AV-7 (US-3 AC-4, S11-D8): 14 days after the record the lapse store's third selection stores LAPSED with its row at
	 * the deadline; a version recorded 13 days ago is not selected; the activation of the lapsed version answers 409
	 * AGREEMENT_NOT_AWAITING_ACTIVATION before its data version is checked.
	 */
	@Test
	void storeDueLapses_signedRecordPastFourteenDays_lapsedThenActivationRefused() throws Exception {
		Chain due = recorded();
		Instant recordedAt = recordedAgo(due.agreementId(), FOURTEEN_DAYS.plusSeconds(1));
		Chain notYet = recorded();
		recordedAgo(notYet.agreementId(), Duration.ofDays(13));
		long dataVersion = rowVersion(due.agreementId());
		Map<String, Object> notYetBefore = versionRow(notYet.agreementId(), 1);

		commands.storeDueLapses();

		assertEquals("LAPSED", versionRow(due.agreementId(), 1).get("status"));
		assertEquals("DRAFTING", agreementRow(due.agreementId()).get("status"));
		assertEquals("VERSION_LAPSED 1 - " + recordedAt.plus(FOURTEEN_DAYS), events(due.agreementId()).getLast());
		assertEquals(1, eventsOf(due.agreementId(), "VERSION_LAPSED"));
		assertEquals(notYetBefore, versionRow(notYet.agreementId(), 1));
		assertEquals("AWAITING_CONFIRMATION", agreementRow(notYet.agreementId()).get("status"));

		Written before = written(due);
		Instant calledAt = now().minus(Duration.ofMinutes(1));
		assertError(activateOnPaper(due.agreementId(), dataVersion, calledAt), 409,
				"AGREEMENT_NOT_AWAITING_ACTIVATION", "[]");
		assertError(activateOnPaper(due.agreementId(), rowVersion(due.agreementId()), calledAt), 409,
				"AGREEMENT_NOT_AWAITING_ACTIVATION", "[]");
		assertEquals(before, written(due));
	}

	/**
	 * DT-1 (S11-D6, S11-D12): both keys always present; the recording statement while version 1 awaits its record, for
	 * every reader, and none before or after; the paper activation statement once it is recorded.
	 */
	@Test
	void detail_awaitingRecordThenRecorded_statementsByState() throws Exception {
		Chain chain = drafted();
		String unitCode = (String) agreementRow(chain.agreementId()).get("unit_code");

		JsonNode drafting = detail(sale, chain.agreementId());
		assertTrue(drafting.has("paperRecordStatement") && drafting.path("paperRecordStatement").isNull(),
				drafting.toString());
		JsonNode draftVersion = drafting.path("versions").path(0);
		assertTrue(draftVersion.has("paperRecord") && draftVersion.path("paperRecord").isNull(), drafting.toString());

		send(chain.agreementId());
		JsonNode awaiting = detail(sale, chain.agreementId());
		JsonNode statement = awaiting.path("paperRecordStatement");
		assertEquals(RecordingStatement.VERSION, statement.path("version").asString(), awaiting.toString());
		assertEquals(RecordingStatement.text(1, unitCode), statement.path("text").asString());
		assertTrue(awaiting.path("activationStatement").isNull(), awaiting.toString());
		assertEquals(statement, detail(manager, chain.agreementId()).path("paperRecordStatement"));

		assertEquals(204, record(sale, List.of(item(chain))).status());

		JsonNode recorded = detail(manager, chain.agreementId());
		assertTrue(recorded.has("paperRecordStatement") && recorded.path("paperRecordStatement").isNull(),
				recorded.toString());
		assertEquals(PaperActivationStatement.VERSION, recorded.path("activationStatement").path("version").asString());
		assertEquals(PaperActivationStatement.text(1), recorded.path("activationStatement").path("text").asString());
		assertTrue(recorded.path("viewerMayDecideActivation").asBoolean(), recorded.toString());
		assertFalse(detail(sale, chain.agreementId()).path("viewerMayDecideActivation").asBoolean());
	}
}
