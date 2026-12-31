package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/** Accounts that confirmed a lead before it went to paper, and what the landlord there says about them (PL-49). */
abstract class OldConfirmationApiTestBase extends CaseAnswerApiTestBase {

	static final String NAME = "Nguyễn Thị Xác Nhận";
	static final String WITHDRAWN = "OWNER_WITHDRAWN";
	static final String NOT_COUNTED = "OWNER_WITHDRAWAL_NOT_COUNTED";
	static final List<String> ANSWERS = List.of("AGREED", "NOT_AGREED", "IN_DOUBT");

	/** An account with its confirmation on a lead; the phone is that of the landlord on paper, null before there is one. */
	record Confirmed(Passed passed, TestUser account, String requestId, String proofId, String phone) {

		String leadId() {
			return passed.leadId();
		}
	}

	Confirmed confirmed(Passed passed) throws Exception {
		return confirmed(passed, false);
	}

	/** @param checked a manager checked the account too */
	Confirmed confirmed(Passed passed, boolean checked) throws Exception {
		TestUser account = owner();
		Issued issued = onAccountPath(() -> checked ? checked(passed, account) : proved(passed, account));
		return new Confirmed(passed, account, issued.requestId(), proofOf(issued), null);
	}

	String proofOf(Issued issued) {
		return jdbc.queryForObject("select id from inventory_owner_proofs where request_id = ?", String.class, issued.requestId());
	}

	/** The Sale records evidence on paper after this confirmation; it waits for its check. */
	Confirmed onPaper(Confirmed confirmed) throws Exception {
		String phone = recordPhone();
		recorded(confirmed.leadId(), NAME, phone);
		return new Confirmed(confirmed.passed(), confirmed.account(), confirmed.requestId(), confirmed.proofId(), phone);
	}

	Confirmed wentToPaper(String text) throws Exception {
		return onPaper(confirmed(house(unique(text))));
	}

	/** The same, with its evidence accepted. */
	Confirmed acceptedOnPaper(String text) throws Exception {
		Confirmed confirmed = wentToPaper(text);
		acceptedRightNow(manager, confirmed.leadId());
		return confirmed;
	}

	/** The same, with the result that was completed on it. */
	Confirmed completedOnPaper(String text) throws Exception {
		Confirmed confirmed = acceptedOnPaper(text);
		readyToComplete(confirmed.passed());
		completed(confirmed.leadId());
		return confirmed;
	}

	/** A manager refused the account before the lead went to paper. */
	Confirmed refusedBefore(String text) throws Exception {
		Confirmed confirmed = confirmed(house(unique(text)));
		String lead = confirmed.leadId();
		SurveyApiTestSupport.ok(onAccountPath(() -> refuse(manager, lead, confirmed.proofId(), "Somebody else answered",
				versionOf(manager, lead))));
		return onPaper(confirmed);
	}

	/** The confirmation lies further back, so that a call between it and now can be told apart from both. */
	void confirmedAt(Confirmed confirmed, Instant at) {
		assertEquals(1, jdbc.update("update inventory_owner_proofs set confirmed_at = ? where id = ?", Timestamp.from(at),
				confirmed.proofId()));
	}

	// ==================== the account ====================

	Result withdrawal(Confirmed confirmed) throws Exception {
		return withdraw(confirmed.account(), confirmed.requestId(), passwordOf(confirmed.account()));
	}

	void heard(Confirmed confirmed) throws Exception {
		Result answer = withdrawal(confirmed);
		assertEquals(204, answer.status(), answer.rawBody());
	}

	void notHeard(Confirmed confirmed) throws Exception {
		assertRefused(404, "NOT_FOUND", withdrawal(confirmed));
	}

	/** The rows of this event on every intake of the lead, the oldest first. */
	List<Map<String, Object>> events(String leadId, String action) {
		return jdbc.queryForList("select e.* from inventory_intake_events e join inventory_intakes i on i.id = e.intake_id"
				+ " where i.lead_id = ? and e.action = ? order by e.occurred_at, e.id", leadId, action);
	}

	// ==================== the landlord ====================

	/** The evidence on paper that was recorded last on the lead, whatever became of it. */
	String latestEvidence(String leadId) {
		return jdbc.queryForObject("select id from inventory_owner_proofs where lead_id = ? and party_id is not null"
				+ " order by recorded_at desc, id desc limit 1", String.class, leadId);
	}

	/** A call to these numbers instead of the meeting. */
	static Map<String, Object> byCall(Map<String, Object> body, String... numbersUsed) {
		return with(with(body, "method", "CALL"), "numbersUsed", List.of(numbersUsed));
	}

	Result contextOf(TestUser caller, String leadId, String proofId) throws Exception {
		return api.get(caller, base(leadId) + "/paper-check-context?proofId=" + proofId);
	}

	/** What the manager reads about the old confirmations beside this evidence. */
	JsonNode confirmationsOf(String leadId, String proofId) throws Exception {
		Result answer = contextOf(manager, leadId, proofId);
		SurveyApiTestSupport.ok(answer);
		JsonNode read = answer.body().path("accountConfirmations");
		assertTrue(read.isObject(), answer.rawBody());
		return read;
	}

	JsonNode confirmationsOf(String leadId) throws Exception {
		return confirmationsOf(leadId, latestEvidence(leadId));
	}

	/** The manager stores this; the answer must be 200. */
	void stored(String leadId, Map<String, Object> body) throws Exception {
		SurveyApiTestSupport.ok(answerOldConfirmations(manager, leadId, body));
	}

	/** The landlord of this evidence says yes right now, which the context offers; no account has a say any more. */
	void yes(String leadId, String proofId) throws Exception {
		JsonNode before = confirmationsOf(leadId, proofId);
		assertTrue(before.path("canStop").asBoolean(false), before.toString());
		assertTrue(before.path("endable").asBoolean(false), before.toString());

		stored(leadId, oldConfirmations(proofId, "AGREED"));

		JsonNode after = confirmationsOf(leadId, proofId);
		assertFalse(after.path("canStop").asBoolean(true), after.toString());
		assertFalse(after.path("endable").asBoolean(true), after.toString());
		assertTrue(after.path("answers").path(0).path("holds").asBoolean(false), after.toString());
	}

	/** The latest evidence of the lead takes it. */
	void yes(String leadId) throws Exception {
		yes(leadId, latestEvidence(leadId));
	}

	/** A no or a doubt goes through, and the accounts have their say. */
	void undone(String leadId, String proofId, String answer) throws Exception {
		stored(leadId, oldConfirmations(proofId, answer));
		JsonNode after = confirmationsOf(leadId, proofId);
		assertTrue(after.path("canStop").asBoolean(false), after.toString());
		assertFalse(after.path("answers").path(0).path("holds").asBoolean(true), after.toString());
	}

	List<Map<String, Object>> answersOn(String leadId) {
		return jdbc.queryForList("select * from inventory_old_confirmation_answers where lead_id = ? order by recorded_at, id", leadId);
	}

	/** This answer is refused with the code at these fields, and nothing is stored. */
	void assertNotStored(int status, String code, String leadId, Map<String, Object> body, String... fields) throws Exception {
		List<Map<String, Object>> before = answersOn(leadId);
		assertNothingStored(status, code, leadId, () -> answerOldConfirmations(manager, leadId, body), fields);
		assertEquals(before, answersOn(leadId));
	}

	/** The call or the meeting is not enough, for these fields; the context cannot know that before. */
	void notEnough(String leadId, Map<String, Object> body, String... fields) throws Exception {
		assertNotStored(400, "PAPER_CHECK_INCOMPLETE", leadId, body, fields);
	}

	/** No call is enough for a yes with this evidence, which the context says beforehand while it shows the evidence. */
	void noYes(String code, String leadId, String proofId) throws Exception {
		Result context = contextOf(manager, leadId, proofId);
		if (context.status() == 200) {
			JsonNode read = context.body().path("accountConfirmations");
			assertFalse(read.path("endable").asBoolean(true), read.toString());
		} else {
			assertEquals(404, context.status(), context.rawBody());
		}
		assertNotStored(409, code, leadId, oldConfirmations(proofId, "AGREED"));
	}

	String stateOfResult(String leadId) throws Exception {
		return blockOk(leader, leadId).path("readiness").path("state").asString();
	}
}
