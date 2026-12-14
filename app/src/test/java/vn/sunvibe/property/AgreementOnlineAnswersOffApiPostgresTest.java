package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.brokerage.AgreementFixture;
import vn.sunvibe.brokerage.core.domain.model.agreement.ActivationStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperActivationStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.RecordingStatement;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * The landlord's online answers switched off, as in every deployed environment (brokerage-agreement BR-10's last bullet,
 * US-2 AC-2, US-3 AC-2, E-19; E05-S11 spec S11-D6, S11-D16, criteria OP-1, OP-2 and the closed cases of AV-3 and AV-4):
 * the landlord's list, confirmation and rejection answer 404 and write nothing, and the activation takes the call time
 * on a paper basis only. It extends {@link IntakeApiTestBase} with this switch as
 * {@link AgreementSendSwitchOffApiPostgresTest} does with its own, so this class has a context and database of its own. A
 * version the landlord confirmed online, which no request can make here, is set up from a locked one by SQL as an old
 * row. Needs Docker.
 */
@TestPropertySource(properties = "app.brokerage.owner-online-answers.enabled=false")
// The switch makes a context (and a database on the shared server) no other class reuses: close it after the class so
// it does not stay among the suite's cached contexts in the test JVM's heap, as ChecklistConcurrencyPostgresTest does
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AgreementOnlineAnswersOffApiPostgresTest extends IntakeApiTestBase {

	private static final String AGREEMENTS = "/api/v1/staff/brokerage-agreements";
	private static final String ME = "/api/v1/me/brokerage-agreements";
	private static final String UNKNOWN = "01JUNKNOWN0000000000000000";
	private static final String NUMBER = "HDMG-2026/052";
	private static final String OWNER_NAME = "Tran Thi B";
	private static final String NAME = "Nguyen Van A";
	private static final String TITLE = "Director";
	private static final String PAPER = PaperActivationStatement.VERSION;

	private final List<String> created = new ArrayList<>();
	private final List<String> owners = new ArrayList<>();

	@Override
	String phonePrefix() {
		return "0892";
	}

	@AfterAll
	void deleteAgreementsAndNotices() {
		AgreementFixture.delete(jdbc, created);
		for (String owner : owners) {
			jdbc.update("delete from auth_email_notifications where user_id = ?", owner);
		}
	}

	// ==================== fixtures ====================

	private record Chain(String leadId, TestUser owner, String unitId, String agreementId) {
	}

	/** A house lead of {@code sale} with a completed intake for a new owner, the Sale's draft on its unit, locked. */
	private Chain locked() throws Exception {
		Passed passed = house(unique("Answers Off Street"));
		TestUser owner = owner();
		owners.add(owner.userId());
		checked(passed, owner);
		SurveyApiTestSupport.ok(createTarget(passed.leadId(), null));
		available(passed.leadId(), passed.spaceIds(), "VACANT");
		completed(passed.leadId());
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
		Result sent = api.post(sale, AGREEMENTS + "/" + id + "/draft/submission",
				Map.of("expectedDataVersion", rowVersion(id)));
		assertEquals(204, sent.status(), sent.rawBody());
		return new Chain(passed.leadId(), owner, unit, id);
	}

	/** {@link #locked()} with its signed paper recorded by the Sale (E05-S11 spec 4.1): a contract signed today. */
	private Chain recorded() throws Exception {
		Chain chain = locked();
		Map<String, Object> document = new LinkedHashMap<>();
		document.put("type", "CONTRACT");
		document.put("number", NUMBER);
		document.put("signedOn", today().toString());
		document.put("ownerSignatoryName", OWNER_NAME);
		document.put("sunvibeSignatoryName", NAME);
		document.put("sunvibeSignatoryTitle", TITLE);
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("agreementId", chain.agreementId());
		item.put("versionNo", 1);
		item.put("expectedDataVersion", rowVersion(chain.agreementId()));
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("statementVersion", RecordingStatement.VERSION);
		body.put("document", document);
		body.put("versions", List.of(item));
		Result answer = api.post(sale, AGREEMENTS + "/paper-records", body);
		assertEquals(204, answer.status(), answer.rawBody());
		return chain;
	}

	/**
	 * Version 1, locked by the Sale, as the landlord's online confirmation left it before the switch closed (spec OP-2):
	 * OWNER_CONFIRMED with the answer columns the owner-answer CHECK requires
	 * ({@code V202611171501__add_brokerage_agreement_version_owner_answer.sql}), the agreement still AWAITING_CONFIRMATION
	 * from the lock.
	 *
	 * @return the time of the answer
	 */
	private Instant confirmedOnline(Chain chain) {
		Instant answered = now();
		jdbc.update("update brokerage_agreement_versions set status = 'OWNER_CONFIRMED', owner_answer = 'CONFIRMED',"
				+ " owner_answered_by = ?, owner_answered_at = ?, owner_statement_version = ? where agreement_id = ?"
				+ " and version_no = 1", chain.owner().userId(), Timestamp.from(answered), AgreementStatement.VERSION,
				chain.agreementId());
		return answered;
	}

	// ==================== HTTP ====================

	private Result confirm(TestUser caller, String password, String agreementId) throws Exception {
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("agreementId", agreementId);
		item.put("versionNo", 1);
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("currentPassword", password);
		body.put("statementVersion", AgreementStatement.VERSION);
		body.put("versions", List.of(item));
		return api.post(caller, ME + "/confirmations", body);
	}

	private Result reject(TestUser caller, String agreementId, String reason) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("versionNo", 1);
		body.put("reason", reason);
		return api.post(caller, ME + "/" + agreementId + "/rejection", body);
	}

	/** The paper body of the activation (E05-S11 spec 4.3), version 1, no document field; the call time when given. */
	private static Map<String, Object> paperBody(long dataVersion, String statement, Instant calledAtOrNull) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("expectedDataVersion", dataVersion);
		body.put("versionNo", 1);
		body.put("statementVersion", statement);
		if (calledAtOrNull != null) {
			body.put("ownerCalledAt", calledAtOrNull.toString());
		}
		return body;
	}

	/** The old body of E05-S6: the four document fields with valid values, no call time. */
	private static Map<String, Object> oldBody(long dataVersion) {
		Map<String, Object> body = paperBody(dataVersion, ActivationStatement.VERSION, null);
		body.put("documentNumber", NUMBER);
		body.put("signedOn", today().toString());
		body.put("sunvibeSignatoryName", NAME);
		body.put("sunvibeSignatoryTitle", TITLE);
		return body;
	}

	private Result activation(TestUser caller, String agreementId, Map<String, Object> body) throws Exception {
		return api.post(caller, AGREEMENTS + "/" + agreementId + "/activation", body);
	}

	private Result refuse(String agreementId, long dataVersion, String type) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("expectedDataVersion", dataVersion);
		body.put("versionNo", 1);
		body.put("reasonType", type);
		return api.post(manager, AGREEMENTS + "/" + agreementId + "/activation-refusal", body);
	}

	private JsonNode detail(TestUser caller, String agreementId) throws Exception {
		Result answer = api.get(caller, AGREEMENTS + "/" + agreementId);
		assertEquals(200, answer.status(), answer.rawBody());
		return answer.body();
	}

	// ==================== reading rows ====================

	private Map<String, Object> versionRow(String agreementId) {
		return jdbc.queryForMap("select * from brokerage_agreement_versions where agreement_id = ? and version_no = 1",
				agreementId);
	}

	private Map<String, Object> agreementRow(String agreementId) {
		return jdbc.queryForMap("select * from brokerage_agreements where id = ?", agreementId);
	}

	private long rowVersion(String agreementId) {
		return jdbc.queryForObject("select version from brokerage_agreements where id = ?", Long.class, agreementId);
	}

	/** The agreement's history as "event version actor", oldest first. */
	private List<String> events(String agreementId) {
		return jdbc.queryForList("select event_type || ' ' || version_no || ' ' || coalesce(actor_user_id, '-') from"
				+ " brokerage_agreement_events where agreement_id = ? order by occurred_at, id", String.class, agreementId);
	}

	/** The minute of version 1's paper record: the earliest call time its activation accepts. */
	private Instant recordedMinute(String agreementId) {
		return ((Timestamp) versionRow(agreementId).get("paper_recorded_at")).toInstant().truncatedTo(ChronoUnit.MINUTES);
	}

	private int reauthFailures(TestUser user) {
		return count("select reauth_failed_attempts from users where id = ?", user.userId());
	}

	/** Everything a refused request must leave as it was: version, agreement, history, access, outbox, notice rows. */
	private record Written(Map<String, Object> agreement, List<Map<String, Object>> versions, List<String> events,
			int accessRows, int outbox, int notices) {
	}

	private Written written(Chain chain) {
		return new Written(agreementRow(chain.agreementId()), jdbc.queryForList("select * from"
				+ " brokerage_agreement_versions where agreement_id = ? order by version_no", chain.agreementId()),
				events(chain.agreementId()),
				count("select count(*) from brokerage_agreement_access_logs where agreement_id = ?", chain.agreementId()),
				count("select count(*) from outbox_events where aggregate_id = ?", chain.unitId()),
				count("select count(*) from auth_email_notifications where user_id = ?", chain.owner().userId()));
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

	/** A 400 VALIDATION_FAILED with one entry per field in this order, none with accepted values, no value quoted. */
	private static void assertFields(Result answer, String... fields) {
		assertEquals(400, answer.status(), answer.rawBody());
		assertEquals("VALIDATION_FAILED", answer.body().path("code").asString(), answer.rawBody());
		List<String> named = new ArrayList<>();
		for (JsonNode entry : answer.body().path("errors")) {
			named.add(entry.path("field").asString());
			assertTrue(entry.path("allowedValues").isMissingNode(), answer.rawBody());
		}
		assertEquals(List.of(fields), named, answer.rawBody());
		for (String value : List.of(NUMBER, NAME, TITLE)) {
			assertFalse(answer.rawBody().contains(value), answer.rawBody());
		}
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	// ==================== OP-1: the landlord's three operations ====================

	/**
	 * OP-1 (US-2 AC-2, S11-D16): for a version the Sale locked, the landlord's list, the confirmation with the right
	 * password and again with a wrong one, which is not checked, and the rejection answer 404 with no entry; nothing is
	 * written and the version still awaits its record.
	 */
	@Test
	void ownerOperations_switchClosed_404NothingWritten() throws Exception {
		Chain chain = locked();
		Written before = written(chain);
		int failures = reauthFailures(chain.owner());

		assertNotFound(api.get(chain.owner(), ME));
		assertNotFound(confirm(chain.owner(), passwordOf(chain.owner()), chain.agreementId()));
		assertNotFound(confirm(chain.owner(), "wrong-password-0000", chain.agreementId()));
		assertNotFound(reject(chain.owner(), chain.agreementId(), "Not this year"));

		assertEquals(before, written(chain));
		assertEquals(failures, reauthFailures(chain.owner()));
		Map<String, Object> version = versionRow(chain.agreementId());
		assertEquals("AWAITING_OWNER", version.get("status"));
		assertNull(version.get("owner_answer"));
	}

	/** OP-1: without a token each of the three operations answers 401 first. */
	@Test
	void ownerOperations_noToken_401() throws Exception {
		Chain chain = locked();

		for (Result answer : List.of(api.get(null, ME), confirm(null, "any-password-0000", chain.agreementId()),
				reject(null, chain.agreementId(), null))) {
			assertEquals(401, answer.status(), answer.rawBody());
			assertEquals("UNAUTHORIZED", answer.body().path("code").asString(), answer.rawBody());
		}
	}

	// ==================== OP-2, AV-3, AV-4: the activation where the switch is closed ====================

	/**
	 * OP-2 (US-3 AC-2, S11-D6): on a SIGNED-recorded version the old body answers on ownerCalledAt before any read, so a
	 * stale data version does not answer first, and writes nothing; the paper body then activates it.
	 */
	@Test
	void activate_oldBodyOnPaperRecord_calledAtThenActivated() throws Exception {
		Chain chain = recorded();
		Written before = written(chain);
		long dataVersion = rowVersion(chain.agreementId());

		for (long sent : List.of(dataVersion, dataVersion + 1)) {
			assertFields(activation(manager, chain.agreementId(), oldBody(sent)), "ownerCalledAt");
		}
		assertEquals(before, written(chain));

		Instant calledAt = recordedMinute(chain.agreementId());
		Result answer = activation(manager, chain.agreementId(), paperBody(dataVersion, PAPER, calledAt));

		assertEquals(204, answer.status(), answer.rawBody());
		Map<String, Object> version = versionRow(chain.agreementId());
		assertEquals("EFFECTIVE", version.get("status"));
		assertEquals("ACTIVATED", version.get("activation_decision"));
		assertEquals(PAPER, version.get("activation_statement_version"));
		assertEquals(calledAt, ((Timestamp) version.get("owner_called_at")).toInstant());
		assertNull(version.get("signed_document_number"));
		assertEquals("ACTIVE", agreementRow(chain.agreementId()).get("status"));
		assertEquals("ACTIVATED 1 " + manager.userId(), events(chain.agreementId()).getLast());
		assertEquals(before.notices(), written(chain).notices());
	}

	/**
	 * AV-3 where the switch is closed (E-19, BR-10's last bullet; S11-D6): on a version the landlord confirmed online a
	 * call time answers 409 AGREEMENT_PAPER_RECORD_REQUIRED with either statement, the old body 400 on ownerCalledAt;
	 * nothing written; the refusal still takes the version.
	 */
	@Test
	void activate_oldPathSwitchClosed_paperRecordRequiredOrCalledAt() throws Exception {
		Chain chain = locked();
		confirmedOnline(chain);
		Written before = written(chain);
		long dataVersion = rowVersion(chain.agreementId());
		Instant calledAt = now().minus(Duration.ofMinutes(1));

		for (String statement : List.of(ActivationStatement.VERSION, PAPER)) {
			assertError(activation(manager, chain.agreementId(), paperBody(dataVersion, statement, calledAt)), 409,
					"AGREEMENT_PAPER_RECORD_REQUIRED", "[]");
		}
		assertFields(activation(manager, chain.agreementId(), oldBody(dataVersion)), "ownerCalledAt");
		assertEquals(before, written(chain));

		Result refused = refuse(chain.agreementId(), dataVersion, "OWNER_DENIED");

		assertEquals(204, refused.status(), refused.rawBody());
		assertEquals("ACTIVATION_REFUSED", versionRow(chain.agreementId()).get("status"));
		assertEquals("DRAFTING", agreementRow(chain.agreementId()).get("status"));
	}

	/**
	 * AV-3 and DT-1 where the switch is closed (S11-D6): a version the landlord confirmed online answers no activation
	 * statement, since nothing can activate it, while an independent manager may still decide it (the refusal), and it
	 * lapses 14 days after that answer; a SIGNED-recorded version answers the paper statement.
	 */
	@Test
	void detail_oldPathSwitchClosed_noStatementMayDecide() throws Exception {
		Chain chain = locked();
		Instant answered = confirmedOnline(chain);

		JsonNode detail = detail(manager, chain.agreementId());

		assertTrue(detail.has("activationStatement") && detail.path("activationStatement").isNull(), detail.toString());
		assertTrue(detail.path("viewerMayDecideActivation").asBoolean(), detail.toString());
		assertTrue(detail.path("paperRecordStatement").isNull(), detail.toString());
		JsonNode version = detail.path("versions").path(0);
		assertEquals("OWNER_CONFIRMED", version.path("status").asString());
		assertEquals(answered, Instant.parse(version.path("ownerAnsweredAt").asString()));
		assertEquals(answered.plus(Duration.ofDays(14)), Instant.parse(version.path("activateBy").asString()));
		assertTrue(version.path("paperRecord").isNull(), version.toString());
		assertFalse(detail(sale, chain.agreementId()).path("viewerMayDecideActivation").asBoolean());

		Chain paper = recorded();
		JsonNode recorded = detail(manager, paper.agreementId());
		assertEquals(PAPER, recorded.path("activationStatement").path("version").asString(), recorded.toString());
		assertEquals(PaperActivationStatement.text(1), recorded.path("activationStatement").path("text").asString());
		assertTrue(recorded.path("viewerMayDecideActivation").asBoolean(), recorded.toString());
	}

	/**
	 * AV-4 where the switch is closed (US-3 AC-2, BR-17; S11-D6): on a paper basis, the body with valid document fields
	 * and the body with neither answer on ownerCalledAt before any read; a call after now or before the record's minute
	 * answers on ownerCalledAt; a document field beside the call time on itself; no value quoted, nothing written.
	 */
	@Test
	void activate_bodiesWithoutCallTime_calledAtEntry() throws Exception {
		Chain chain = recorded();
		Written before = written(chain);
		long dataVersion = rowVersion(chain.agreementId());
		Instant minute = recordedMinute(chain.agreementId());

		for (String agreementId : List.of(chain.agreementId(), UNKNOWN)) {
			assertFields(activation(manager, agreementId, oldBody(dataVersion)), "ownerCalledAt");
			assertFields(activation(manager, agreementId, paperBody(dataVersion, PAPER, null)), "ownerCalledAt");
		}
		assertFields(activation(manager, chain.agreementId(), paperBody(dataVersion, PAPER,
				now().plus(Duration.ofHours(1)))), "ownerCalledAt");
		assertFields(activation(manager, chain.agreementId(), paperBody(dataVersion, PAPER, minute.minusSeconds(1))),
				"ownerCalledAt");
		Map<String, Object> beside = paperBody(dataVersion, PAPER, minute);
		beside.put("sunvibeSignatoryName", NAME);
		assertFields(activation(manager, chain.agreementId(), beside), "sunvibeSignatoryName");

		assertEquals(before, written(chain));
	}
}
