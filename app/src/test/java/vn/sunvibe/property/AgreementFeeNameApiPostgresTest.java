package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.brokerage.AgreementFixture;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperActivationStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.RecordingStatement;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * The fee-name check over HTTP on PostgreSQL (brokerage-agreement BR-8, BR-11, BR-17, E-16, D9-20; E05-S9a spec S9a-D11,
 * FN-3, FN-5, FN-7): a version holding an old English prefill name is not locked for signing and not activated, 409
 * AGREEMENT_FEE_NAME_NOT_ALLOWED with one entry per refused fee, nothing written, and neither the body nor the log quotes
 * the name. On the fixtures of {@link AgreementFeePolicyApiPostgresTest} with the annotations of its base, so the context
 * is shared; the test profile runs the check on. Needs Docker.
 */
@ExtendWith(OutputCaptureExtension.class)
class AgreementFeeNameApiPostgresTest extends IntakeApiTestBase {

	private static final String AGREEMENTS = "/api/v1/staff/brokerage-agreements";
	private static final String CODE = "AGREEMENT_FEE_NAME_NOT_ALLOWED";
	private static final String MESSAGE = "A mandatory fee name is one of the old English prefill names.";
	private static final String ENTRY_MESSAGE = "Write this fee name in Vietnamese.";

	private final List<String> created = new ArrayList<>();
	private final List<String> owners = new ArrayList<>();
	private final List<String> units = new ArrayList<>();

	@Override
	String phonePrefix() {
		return "0894";
	}

	@AfterAll
	void deleteAgreementsAndNotices() {
		AgreementFixture.delete(jdbc, created);
		for (String owner : owners) {
			jdbc.update("delete from auth_email_notifications where user_id = ?", owner);
		}
		for (String unit : units) {
			jdbc.update("delete from outbox_events where aggregate_id = ?", unit);
		}
	}

	// ==================== fixtures ====================

	private record Chain(String leadId, TestUser owner, String unitId, String agreementId) {
	}

	/** A house lead of {@code sale} with a completed intake for a new owner, and the Sale's draft on its unit. */
	private Chain drafted() throws Exception {
		Passed passed = house(unique("Fee Name Street"));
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
		body.put("startDate", today().toString());
		body.put("endDate", today().plusMonths(6).toString());
		Result answer = api.post(sale, AGREEMENTS, body);
		assertEquals(201, answer.status(), answer.rawBody());
		String id = answer.body().path("agreementId").asString();
		created.add(id);
		return new Chain(passed.leadId(), owner, unit, id);
	}

	/** {@link AgreementFeePolicyApiPostgresTest#complete} over today's six months, the fees named as given. */
	@SuppressWarnings("unchecked") // the complete body's terms hold its list of fee bodies
	private Map<String, Object> completeNamed(String agreementId, String... names) {
		Map<String, Object> body = AgreementFeePolicyApiPostgresTest.complete(rowVersion(agreementId));
		body.put("startDate", today().toString());
		body.put("endDate", today().plusMonths(6).toString());
		List<Map<String, Object>> fees = (List<Map<String, Object>>) ((Map<String, Object>) body.get("terms"))
				.get("mandatoryFees");
		for (int i = 0; i < names.length; i++) {
			fees.get(i).put("name", names[i]);
		}
		return body;
	}

	private void save(String agreementId, Map<String, Object> body) throws Exception {
		Result answer = api.put(sale, AGREEMENTS + "/" + agreementId + "/draft", body);
		assertEquals(204, answer.status(), answer.rawBody());
	}

	private Result lock(String agreementId) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("expectedDataVersion", rowVersion(agreementId));
		return api.post(sale, AGREEMENTS + "/" + agreementId + "/draft/submission", body);
	}

	/** The assignee records the signed paper of version 1: a contract signed today. */
	private void recordPaper(String agreementId) throws Exception {
		Map<String, Object> document = new LinkedHashMap<>();
		document.put("type", "CONTRACT");
		document.put("number", "HDMG-2026/014");
		document.put("signedOn", today().toString());
		document.put("ownerSignatoryName", "Tran Thi B");
		document.put("sunvibeSignatoryName", "Nguyen Van A");
		document.put("sunvibeSignatoryTitle", "Director");
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("agreementId", agreementId);
		item.put("versionNo", 1);
		item.put("expectedDataVersion", rowVersion(agreementId));
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("statementVersion", RecordingStatement.VERSION);
		body.put("document", document);
		body.put("versions", List.of(item));
		Result answer = api.post(sale, AGREEMENTS + "/paper-records", body);
		assertEquals(204, answer.status(), answer.rawBody());
	}

	/** An independent manager activates version 1 on paper, the call at the record's minute. */
	private Result activateOnPaper(String agreementId) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("expectedDataVersion", rowVersion(agreementId));
		body.put("versionNo", 1);
		body.put("statementVersion", PaperActivationStatement.VERSION);
		body.put("ownerCalledAt", ((Timestamp) versionRow(agreementId).get("paper_recorded_at")).toInstant()
				.truncatedTo(ChronoUnit.MINUTES).toString());
		return api.post(manager, AGREEMENTS + "/" + agreementId + "/activation", body);
	}

	/** A version locked while the check was off: the name written into its stored fee by SQL. */
	private void storedFeeName(String agreementId, int feeNo, String name) {
		assertEquals(1, jdbc.update("update brokerage_agreement_version_fees set name = ? where fee_no = ? and version_id ="
				+ " (select id from brokerage_agreement_versions where agreement_id = ? and version_no = 1)", name, feeNo,
				agreementId));
	}

	// ==================== reading rows ====================

	private Map<String, Object> versionRow(String agreementId) {
		return jdbc.queryForMap("select * from brokerage_agreement_versions where agreement_id = ? and version_no = 1",
				agreementId);
	}

	private long rowVersion(String agreementId) {
		return jdbc.queryForObject("select version from brokerage_agreements where id = ?", Long.class, agreementId);
	}

	/** Everything a refused lock or activation must leave as it was. */
	private record Written(Map<String, Object> agreement, Map<String, Object> version, List<String> fees,
			List<String> events, int notices, int outbox) {
	}

	private Written written(Chain chain) {
		return new Written(jdbc.queryForMap("select * from brokerage_agreements where id = ?", chain.agreementId()),
				versionRow(chain.agreementId()),
				jdbc.queryForList("select f.fee_no || '|' || f.name from brokerage_agreement_version_fees f"
						+ " join brokerage_agreement_versions v on v.id = f.version_id where v.agreement_id = ?"
						+ " order by f.fee_no", String.class, chain.agreementId()),
				jdbc.queryForList("select event_type || ' ' || version_no from brokerage_agreement_events"
						+ " where agreement_id = ? order by occurred_at, id", String.class, chain.agreementId()),
				jdbc.queryForObject("select count(*) from auth_email_notifications where user_id = ?", Integer.class,
						chain.owner().userId()),
				jdbc.queryForObject("select count(*) from outbox_events where aggregate_id = ?", Integer.class,
						chain.unitId()));
	}

	private static void assertRefusedAt(Result answer, int... positions) {
		assertEquals(409, answer.status(), answer.rawBody());
		assertEquals(CODE, answer.body().path("code").asString(), answer.rawBody());
		assertEquals(MESSAGE, answer.body().path("message").asString(), answer.rawBody());
		StringBuilder errors = new StringBuilder("[");
		for (int i = 0; i < positions.length; i++) {
			errors.append(i == 0 ? "" : ",").append("{\"field\":\"terms.mandatoryFees[").append(positions[i])
					.append("].name\",\"message\":\"").append(ENTRY_MESSAGE).append("\"}");
		}
		assertEquals(errors.append("]").toString(), answer.body().path("errors").toString(), answer.rawBody());
	}

	// ==================== FN-3: the lock ====================

	/**
	 * FN-3 (E-16, BR-8): locking a draft whose fee at position 1 is "Water" answers 409 with that one entry and writes
	 * nothing; the same draft saved with "Nước" then locks.
	 */
	@Test
	void lock_englishFeeNameAtPositionOne_refusedThenVietnameseLocks() throws Exception {
		Chain chain = drafted();
		save(chain.agreementId(), completeNamed(chain.agreementId(), "Điện", "Water"));
		Written before = written(chain);

		assertRefusedAt(lock(chain.agreementId()), 1);

		assertEquals(before, written(chain));
		save(chain.agreementId(), completeNamed(chain.agreementId(), "Điện", "Nước"));
		Result locked = lock(chain.agreementId());
		assertEquals(204, locked.status(), locked.rawBody());
		assertEquals("AWAITING_OWNER", versionRow(chain.agreementId()).get("status"));
	}

	// ==================== FN-5: the activation of a version locked while the check was off ====================

	/**
	 * FN-5 (BR-11, E-16): a version locked with an English name while the check was off (written by SQL after the lock),
	 * then recorded on paper, is refused at its activation with the same 409, its position as the entry; nothing written.
	 */
	@Test
	void activate_lockedWhileCheckOff_refused() throws Exception {
		Chain chain = drafted();
		save(chain.agreementId(), completeNamed(chain.agreementId(), "Điện", "Nước"));
		Result locked = lock(chain.agreementId());
		assertEquals(204, locked.status(), locked.rawBody());
		storedFeeName(chain.agreementId(), 1, "Electricity");
		recordPaper(chain.agreementId());
		Written before = written(chain);

		assertRefusedAt(activateOnPaper(chain.agreementId()), 0);

		assertEquals(before, written(chain));
		assertEquals("OWNER_CONFIRMED", versionRow(chain.agreementId()).get("status"));
	}

	// ==================== FN-7: no fee name in a body or the log ====================

	/** FN-7 (BR-17; spec 4.4): neither refusal's body, nor the log of the requests, quotes a fee name. */
	@Test
	void refusal_bodyAndLog_quoteNoFeeName(CapturedOutput output) throws Exception {
		int mark = output.getOut().length();
		Chain lockChain = drafted();
		save(lockChain.agreementId(), completeNamed(lockChain.agreementId(), "Service fee", "WATER"));
		Result lockAnswer = lock(lockChain.agreementId());
		assertRefusedAt(lockAnswer, 0, 1);

		Chain activationChain = drafted();
		save(activationChain.agreementId(), completeNamed(activationChain.agreementId(), "Điện", "Nước"));
		assertEquals(204, lock(activationChain.agreementId()).status());
		storedFeeName(activationChain.agreementId(), 2, "Parking");
		recordPaper(activationChain.agreementId());
		Result activationAnswer = activateOnPaper(activationChain.agreementId());
		assertRefusedAt(activationAnswer, 1);

		List<String> names = List.of("Service fee", "WATER", "Parking");
		for (Result answer : List.of(lockAnswer, activationAnswer)) {
			for (String name : names) {
				assertFalse(answer.rawBody().contains(name), name + " in " + answer.rawBody());
			}
		}
		String logged = output.getOut().substring(mark);
		for (String name : names) {
			assertFalse(logged.contains(name), name + " in the output");
		}
	}

	// ==================== FN-6: an agreement in effect keeps working ====================

	/**
	 * FN-6 (D9-20: no change to activated versions): an agreement in effect whose version holds "Electricity" (written by
	 * SQL after the activation) keeps its advertising answer, and the photo withdrawal and the termination still work.
	 */
	@Test
	void inEffect_englishFeeName_answerWithdrawalAndTerminationWork() throws Exception {
		Chain chain = drafted();
		String id = chain.agreementId();
		units.add(chain.unitId());
		save(id, completeNamed(id, "Điện", "Nước"));
		assertEquals(204, lock(id).status());
		recordPaper(id);
		Result activated = activateOnPaper(id);
		assertEquals(204, activated.status(), activated.rawBody());
		JsonNode before = advertising(id);

		storedFeeName(id, 1, "Electricity");

		JsonNode after = advertising(id);
		for (String field : List.of("allowed", "reasonGroups", "photoConsent")) {
			assertEquals(before.path(field), after.path(field), field);
		}
		assertTrue(after.path("termsInEffect").toString().contains("Electricity"), after.toString());
		Map<String, Object> withdrawal = new LinkedHashMap<>();
		withdrawal.put("type", "EXTERIOR");
		withdrawal.put("reportedOn", today().toString());
		withdrawal.put("channel", "PHONE_CALL");
		withdrawal.put("source", "The owner called about the outside photos.");
		Result withdrawn = api.post(sale, AGREEMENTS + "/" + id + "/photo-consent-withdrawals", withdrawal);
		assertEquals(204, withdrawn.status(), withdrawn.rawBody());
		Map<String, Object> termination = new LinkedHashMap<>();
		termination.put("type", "OWNER_WITHDREW");
		termination.put("reportedOn", today().toString());
		termination.put("channel", "PHONE_CALL");
		Result terminated = api.post(sale, AGREEMENTS + "/" + id + "/termination", termination);
		assertEquals(204, terminated.status(), terminated.rawBody());
		assertEquals("TERMINATED", jdbc.queryForObject("select status from brokerage_agreements where id = ?",
				String.class, id));
	}

	private JsonNode advertising(String agreementId) throws Exception {
		Result answer = api.get(sale, AGREEMENTS + "/" + agreementId);
		assertEquals(200, answer.status(), answer.rawBody());
		return answer.body().path("advertising");
	}
}
