package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * What a manager says about two owners against each command it can meet (property-create paper-owner spec 4.10, 6.1, 6.3).
 * Another connection holds the row that both need and they queue behind it in a known order, so each race has one outcome.
 * Needs Docker.
 */
class CaseAnswerConcurrencyPostgresTest extends CaseAnswerApiTestBase {

	private static final String NAME = "Đỗ Thị Cùng Lúc";
	private static final String MOVED_ON = "CONCURRENT_MODIFICATION";
	private static final String NO_EVIDENCE = "OWNER_PROOF_REQUIRED";

	@Override
	String phonePrefix() {
		return "0814";
	}

	private Hold leadHeld(String leadId) throws Exception {
		return new Hold("select id from owner_leads where id = ? for no key update", leadId);
	}

	private record Answers(Result first, Result second) {
	}

	/** Both wait behind the row that is held, in this order; then it is let go. */
	private Answers inOrder(Hold held, Callable<Result> first, Callable<Result> second) throws Exception {
		return ports.withRecordWaitOfTheCommand(() -> {
			Future<Result> one;
			Future<Result> two;
			try (held) {
				one = executor.submit(first);
				awaitWaiters(1);
				two = executor.submit(second);
				awaitWaiters(2);
			}
			return new Answers(one.get(60, TimeUnit.SECONDS), two.get(60, TimeUnit.SECONDS));
		});
	}

	/** The command waits while another connection holds what this takes, and goes on with what this has changed. */
	private Result during(Runnable change, Callable<Result> command) throws Exception {
		return ports.withRecordWaitOfTheCommand(() -> {
			Future<Result> late;
			try (Hold hold = new Hold(change)) {
				late = executor.submit(command);
				awaitWaiters(1);
			}
			return late.get(60, TimeUnit.SECONDS);
		});
	}

	/** The answer as this manager read the case before the race. */
	private Callable<Result> answering(TestUser caller, String caseId, String proofId, String otherProofIdOrNull, String answer) {
		Map<String, Object> body = ownerAnswer(caseId, proofId, otherProofIdOrNull, answer);
		return () -> answer(caller, caseId, body);
	}

	private Callable<Result> answering(TestUser caller, String caseId, String proofId, String answer) {
		return answering(caller, caseId, proofId, null, answer);
	}

	private Callable<Result> deciding(TestUser caller, String caseId, String proceedingOrNull, String answerOrNull) {
		Map<String, Object> body = decision(caseId, "SAME_ASSET", proceedingOrNull, answerOrNull);
		return () -> decide(caller, caseId, body);
	}

	/** The completion with what the Sale read before the race. */
	private Callable<Result> completing(String leadId, String previewHash) throws Exception {
		Long version = versionOf(sale, leadId);
		return () -> complete(sale, leadId, version, previewHash);
	}

	private List<Object> given(String caseId) {
		return answersOf(caseId).stream().map(row -> row.get("answer")).toList();
	}

	private Object lastAnsweredAt(String caseId) {
		return answersOf(caseId).getLast().get("answered_at");
	}

	// ==================== two managers ====================

	@Test
	void answers_atOnce_oneWins() throws Exception {
		Asked asked = asked("Race Two Answers");
		String proofId = proofInForce(asked.leadId());
		ruledSame(asked.caseId(), OTHER);
		TestUser third = staff("Race Third Manager", "SALES_MANAGER");

		Answers answers = inOrder(leadHeld(asked.leadId()), answering(admin, asked.caseId(), proofId, SAME),
				answering(third, asked.caseId(), proofId, OTHER));

		SurveyApiTestSupport.ok(answers.first());
		assertRefused(409, MOVED_ON, answers.second());
		assertEquals(List.of(OTHER, SAME), given(asked.caseId()));
	}

	/** The first one needs no answer, for one landlord owns both, so the evidence is still there for the second one. */
	@Test
	void decisions_atOnce_twoHomes_oneWins() throws Exception {
		Asked asked = asked("Race Two Homes");
		String own = openCase(asked.leadId(), homeOf(asked.record(), "Race Own Home"));
		String proofId = proofInForce(asked.leadId());

		Answers answers = inOrder(leadHeld(asked.leadId()), deciding(manager, own, null, null),
				deciding(admin, asked.caseId(), null, SAME));

		SurveyApiTestSupport.ok(answers.first());
		assertRefused(409, "INTAKE_STATE", answers.second());
		assertEquals(List.of("case." + own), fieldsOf(answers.second()));
		assertEquals("OPEN", caseRow(asked.caseId()).get("status"));
		assertEquals(List.of(), answersOf(asked.caseId()));
		assertEquals(proofId, proofInForce(asked.leadId()));
	}

	// ==================== the completion of the waiting intake ====================

	/** "Same person" led this intake to the home, and all that its completion needs is there. */
	private Asked ledAndReady(String text) throws Exception {
		Asked asked = asked(text);
		ruledSame(asked.caseId(), SAME);
		acceptedNow(asked.leadId(), asked.home().record());
		readyToLinkThere(asked.waiting(), asked.home().propertyId());
		return asked;
	}

	private String firstEvidence(String caseId) {
		return (String) answersOf(caseId).getFirst().get("waiting_proof_id");
	}

	@Test
	void correction_vsCompletionOfTheWaitingIntake() throws Exception {
		Asked corrected = ledAndReady("Race Corrected First");
		String proofId = proofInForce(corrected.leadId());
		Answers answeredFirst = inOrder(leadHeld(corrected.leadId()),
				answering(admin, corrected.caseId(), firstEvidence(corrected.caseId()), OTHER),
				completing(corrected.leadId(), previewOk(corrected.leadId()).path("previewHash").asString()));
		SurveyApiTestSupport.ok(answeredFirst.first());
		assertRefused(409, NO_EVIDENCE, answeredFirst.second());
		assertEquals(lastAnsweredAt(corrected.caseId()), proofRow(proofId).get("voided_at"));
		assertEquals("DRAFT", intakeRow(corrected.leadId()).get("status"));
		assertNull(intakeRow(corrected.leadId()).get("result_property_id"));

		Asked completed = ledAndReady("Race Completed First");
		String proofOfTheResult = proofInForce(completed.leadId());
		Answers completedFirst = inOrder(leadHeld(completed.leadId()),
				completing(completed.leadId(), previewOk(completed.leadId()).path("previewHash").asString()),
				answering(admin, completed.caseId(), firstEvidence(completed.caseId()), OTHER));
		assertEquals(200, completedFirst.first().status(), completedFirst.first().rawBody());
		SurveyApiTestSupport.ok(completedFirst.second());
		Map<String, Object> result = intakeRow(completed.leadId());
		assertEquals("COMPLETED", result.get("status"));
		assertEquals(completed.home().propertyId(), result.get("result_property_id"));
		assertEquals(proofOfTheResult, result.get("proof_id"));
		assertEquals(lastAnsweredAt(completed.caseId()), proofRow(proofOfTheResult).get("voided_at"));
	}

	/** An intake whose completion was ready when a manager ruled that it is this home, of another person: it waits. */
	private record Held(Asked asked, String proofId, Callable<Result> completion) {
	}

	private Held heldWhenReady(String text) throws Exception {
		Home home = home(text + " Home");
		String record = paperOwners().record(recordPhone());
		Passed passed = waiting(text, record, 7200);
		readyToComplete(passed);
		String hash = previewOk(passed.leadId()).path("previewHash").asString();
		Asked asked = new Asked(passed, record, home, openCase(passed.leadId(), home));
		ruledSame(asked.caseId(), OTHER);
		return new Held(asked, proofInForce(passed.leadId()), completing(passed.leadId(), hash));
	}

	@Test
	void samePerson_vsCompletionOfTheWaitingIntake() throws Exception {
		Held completed = heldWhenReady("Race Held Completes");
		String caseId = completed.asked().caseId();
		Answers completedFirst = inOrder(leadHeld(completed.asked().leadId()), completed.completion(),
				answering(admin, caseId, completed.proofId(), SAME));
		assertRefused(409, "INTAKE_STATE", completedFirst.first());
		SurveyApiTestSupport.ok(completedFirst.second());
		assertEquals(lastAnsweredAt(caseId), proofRow(completed.proofId()).get("voided_at"));

		Held answered = heldWhenReady("Race Held Answered");
		Answers answeredFirst = inOrder(leadHeld(answered.asked().leadId()),
				answering(admin, answered.asked().caseId(), answered.proofId(), SAME), answered.completion());
		SurveyApiTestSupport.ok(answeredFirst.first());
		assertRefused(409, NO_EVIDENCE, answeredFirst.second());
		for (Held held : List.of(completed, answered)) {
			assertNull(intakeRow(held.asked().leadId()).get("result_property_id"));
		}
	}

	// ==================== the evidence of the waiting intake ====================

	/**
	 * Two accounts. A decision holds the waiting lead and waits for the other one, and a new selection waits behind it: it ends
	 * the evidence after the ruling, so the manager ruled about an owner who was there.
	 */
	@Test
	void decision_vsNewSelection_evidenceStillCounts() throws Exception {
		onAccountPath(() -> {
			Passed waiting = fixture.parts(leader, sale, "WHOLE_BUILDING", unique("Race Selection"), "P101", "P102");
			TestUser owner = owner();
			Issued issued = proved(waiting.leadId(), waiting.spaceIds().subList(0, 1), owner);
			assertEquals(204, enter(owner, issued.requestId(), started(manager, waiting.leadId())).status());
			String proofId = proofIdOf(waiting.leadId());
			Passed winner = house(unique("Race Selection Winner"));
			checked(winner, owner());
			readyToComplete(winner);
			assertTrue(waiting.leadId().compareTo(winner.leadId()) < 0, "leads are locked in this order");
			String caseId = paperOwners().pairOpen(intakeId(waiting.leadId()), intakeId(winner.leadId()));
			// As the duplicate gate leaves an intake that a case holds
			jdbc.update("update inventory_intakes set status = 'CASE_OPEN', version = version + 1 where id = ?",
					intakeId(waiting.leadId()));
			Long version = versionOf(sale, waiting.leadId());

			Answers answers = inOrder(leadHeld(winner.leadId()), deciding(manager, caseId, intakeId(winner.leadId()), null),
					() -> select(sale, waiting.leadId(), waiting.spaceIds().subList(1, 2), version));

			SurveyApiTestSupport.ok(answers.first());
			SurveyApiTestSupport.ok(answers.second());
			assertTrue(time(proofRow(proofId).get("voided_at")).isAfter(time(caseRow(caseId).get("decided_at"))));
			completed(winner.leadId());
			assertDisputed(winner.leadId());
			return null;
		});
	}

	@Test
	void answer_vsCancel_bothOrders() throws Exception {
		TestUser worker = staff("Race Home Worker", "SALES_MANAGER");
		Asked answered = asked("Race Answer Then Cancel");
		workedOn(answered.home().leadId(), worker);
		String proofId = proofInForce(answered.leadId());
		Map<String, Object> cancelling = cancellation(checkContextOk(worker, answered.leadId()));
		Answers answeredFirst = inOrder(leadHeld(answered.leadId()), deciding(manager, answered.caseId(), null, OTHER),
				() -> cancelPaper(worker, answered.leadId(), cancelling));
		SurveyApiTestSupport.ok(answeredFirst.first());
		assertRefused(403, "CASE_NOT_ALLOWED", answeredFirst.second());
		assertNull(proofRow(proofId).get("cancelled_at"));

		Asked cancelled = asked("Race Cancel Then Answer");
		String cancelledProof = proofInForce(cancelled.leadId());
		ruledSame(cancelled.caseId(), OTHER);
		Map<String, Object> cancellingFirst = cancellation(checkContextOk(manager, cancelled.leadId()));
		Answers cancelledFirst = inOrder(leadHeld(cancelled.leadId()),
				() -> cancelPaper(manager, cancelled.leadId(), cancellingFirst),
				answering(admin, cancelled.caseId(), cancelledProof, SAME));
		SurveyApiTestSupport.ok(cancelledFirst.first());
		assertRefused(409, MOVED_ON, cancelledFirst.second());
		assertEquals(List.of(OTHER), given(cancelled.caseId()));
	}

	/** The first answer ended the evidence and was corrected, so the Sale records the landlord again. */
	private Asked correctedToOther(String text) throws Exception {
		Asked asked = asked(text);
		String proofId = proofInForce(asked.leadId());
		ruledSame(asked.caseId(), SAME);
		answered(admin, asked.caseId(), proofId, OTHER);
		return asked;
	}

	private Callable<Result> recordingAgain(Asked asked) throws Exception {
		Map<String, Object> body = evidence(NAME, (String) party(asked.record()).get("phone"), versionOf(sale, asked.leadId()));
		return () -> record(sale, asked.leadId(), body);
	}

	@Test
	void answer_vsNewEvidence_bothOrders() throws Exception {
		Asked recorded = correctedToOther("Race Recorded First");
		Answers recordedFirst = inOrder(leadHeld(recorded.leadId()), recordingAgain(recorded),
				answering(manager, recorded.caseId(), firstEvidence(recorded.caseId()), SAME));
		SurveyApiTestSupport.ok(recordedFirst.first());
		SurveyApiTestSupport.ok(recordedFirst.second());
		assertEquals(0, count("select count(*) from inventory_owner_proofs where lead_id = ? and voided_at is null",
				recorded.leadId()));
		Map<String, Object> ended = jdbc.queryForMap("select * from inventory_owner_proofs where lead_id = ?"
				+ " and owner_check = 'REQUIRED'", recorded.leadId());
		assertEquals(recorded.record(), ended.get("party_id"));
		assertEquals(lastAnsweredAt(recorded.caseId()), ended.get("voided_at"));

		Asked answered = correctedToOther("Race Answered First");
		Answers answeredFirst = inOrder(leadHeld(answered.leadId()),
				answering(manager, answered.caseId(), firstEvidence(answered.caseId()), SAME), recordingAgain(answered));
		SurveyApiTestSupport.ok(answeredFirst.first());
		SurveyApiTestSupport.ok(answeredFirst.second());
		assertEquals(answered.home().record(), partyOf(answered.leadId()));
	}

	/** The evidence of either side as its manager read it, corrected. */
	private Callable<Result> correcting(String leadId) throws Exception {
		Map<String, Object> body = correction(leadId);
		return () -> correct(manager, leadId, body);
	}

	/**
	 * An answer speaks of the last acceptance for the owner on the side that waits, and a correction leaves that one standing: the
	 * answer goes through, and ends the corrected copy as it ends evidence that was recorded again. On the other side the copy is
	 * evidence that its author has not read. An answer that ended the evidence leaves none to correct.
	 */
	@Test
	void correction_vsAnswerOnTheCase() throws Exception {
		Pair corrected = decidedPair("Race Correction Answer", OTHER);
		String waitingLead = corrected.waiting().leadId();
		Answers waitingFirst = inOrder(leadHeld(waitingLead), correcting(waitingLead),
				answering(admin, corrected.caseId(), corrected.waitingProof(), corrected.winnerProof(), SAME));
		SurveyApiTestSupport.ok(waitingFirst.first());
		SurveyApiTestSupport.ok(waitingFirst.second());
		assertEquals(List.of(OTHER, SAME), given(corrected.caseId()));
		Map<String, Object> copy = jdbc.queryForMap("select * from inventory_owner_proofs where lead_id = ?"
				+ " and owner_check = 'REQUIRED'", waitingLead);
		assertEquals(lastAnsweredAt(corrected.caseId()), copy.get("voided_at"));

		Pair unread = decidedPair("Race Winner Correction Answer", OTHER);
		String winnerLead = unread.winner().leadId();
		Answers winnerFirst = inOrder(leadHeld(winnerLead), correcting(winnerLead),
				answering(admin, unread.caseId(), unread.waitingProof(), unread.winnerProof(), SAME));
		SurveyApiTestSupport.ok(winnerFirst.first());
		assertRefused(409, MOVED_ON, winnerFirst.second());
		assertEquals(List.of(OTHER), given(unread.caseId()));

		Pair answered = decidedPair("Race Answer Correction", OTHER);
		String waiting = answered.waiting().leadId();
		Answers answeredFirst = inOrder(leadHeld(waiting),
				answering(admin, answered.caseId(), answered.waitingProof(), answered.winnerProof(), SAME), correcting(waiting));
		SurveyApiTestSupport.ok(answeredFirst.first());
		assertRefused(409, "INTAKE_STATE", answeredFirst.second());
		assertEquals(List.of(OTHER, SAME), given(answered.caseId()));
		assertNull(proofRow(answered.waitingProof()).get("corrected_at"));
	}

	// ==================== what the caller read about the other side ====================

	@Test
	void answer_vsWinnerRecordedAgain_409() throws Exception {
		Pair pair = decidedPair("Race Winner Again", OTHER);
		String winner = pair.winner().leadId();

		Result late = during(() -> {
			jdbc.queryForList("select id from owner_leads where id = ? for no key update", winner);
			acceptedNow(winner, pair.winnerRecord());
		}, answering(admin, pair.caseId(), pair.waitingProof(), pair.winnerProof(), SAME));

		assertRefused(409, MOVED_ON, late);
		assertEquals(List.of(OTHER), given(pair.caseId()));
		assertNull(proofRow(pair.waitingProof()).get("voided_at"));
		answered(admin, pair.caseId(), pair.waitingProof(), proofInForce(winner), SAME);
	}

	/** The home has another owner once the decision has waited for the record of the first one: nobody was asked about them. */
	@Test
	void decision_vsNewOwnerOfTheHome_409() throws Exception {
		Asked asked = asked("Race New Owner");
		String next = paperOwners().record(recordPhone());
		List<Object> before = storedOfCase(asked.caseId());

		Result late = during(() -> {
			jdbc.queryForList("select id from landlord_parties where id = ? for no key update", asked.home().record());
			jdbc.update("update property_ownerships set party_id = ? where property_id = ? and relation_type = 'OWNER'", next,
					asked.home().propertyId());
		}, deciding(manager, asked.caseId(), null, SAME));

		assertRefused(409, MOVED_ON, late);
		assertEquals(before, storedOfCase(asked.caseId()));
	}

	// ==================== who may answer ====================

	/**
	 * Whoever typed a contact may answer while others have verified it. That ends on another lead while their answer waits for
	 * the record, so it is asked again once the record is held (spec 5.2).
	 */
	@Test
	void answer_typerMayNoLonger_askedAgain() throws Exception {
		for (boolean decides : List.of(true, false)) {
			for (boolean ofTheHome : List.of(true, false)) {
				TestUser typer = staff("Race Typer", "SALES_MANAGER");
				Asked asked = asked("Race Typer");
				if (!decides) {
					ruledSame(asked.caseId(), OTHER);
				}
				String record = ofTheHome ? asked.home().record() : asked.record();
				jdbc.update("update landlord_parties set phone_by_user_id = ? where id = ?", typer.userId(), record);
				Callable<Result> command = decides ? deciding(typer, asked.caseId(), null, SAME)
						: answering(typer, asked.caseId(), proofInForce(asked.leadId()), SAME);
				List<Object> before = storedOfCase(asked.caseId());

				Result late = during(() -> jdbc.update("update landlord_parties set checked_at = null, version = version + 1"
						+ " where id = ?", record), command);

				assertRefused(403, "CASE_NOT_ALLOWED", late);
				assertEquals(before, storedOfCase(asked.caseId()));
				assertEquals(1, accessRows(asked.leadId(), DENIED));
			}
		}
	}

	/** A decision waits 3 seconds for the record of the home's landlord and not for whoever holds it (paper-owner spec 6.1). */
	@Test
	void decision_recordLockHeld_409() throws Exception {
		Asked asked = asked("Race Record Held Decision");

		assertRecordHeld409(asked.home().record(), asked.caseId(), deciding(manager, asked.caseId(), null, SAME));

		assertEquals(List.of(SAME), given(asked.caseId()));
	}

	/** So does an answer about a decided case, here for the record of the waiting intake. */
	@Test
	void answer_recordLockHeld_409() throws Exception {
		Asked asked = asked("Race Record Held Answer");
		ruledSame(asked.caseId(), OTHER);

		assertRecordHeld409(asked.record(), asked.caseId(), answering(admin, asked.caseId(), proofInForce(asked.leadId()), SAME));

		assertEquals(List.of(OTHER, SAME), given(asked.caseId()));
	}

	/** The refusal comes while the record is held, and stores nothing; the same command goes through once the record is free. */
	private void assertRecordHeld409(String record, String caseId, Callable<Result> command) throws Exception {
		List<Object> before = storedOfCase(caseId);

		try (Hold hold = new Hold("select id from landlord_parties where id = ? for no key update", record)) {
			assertRefused(409, MOVED_ON, command.call());
		}

		assertEquals(before, storedOfCase(caseId));
		SurveyApiTestSupport.ok(command.call());
	}

	/** Whoever takes over a side while their answer waits for its lead works on it from then on. */
	@Test
	void answer_callerBecameAssignee_403() throws Exception {
		for (boolean winnerSide : List.of(false, true)) {
			Pair pair = decidedPair("Race New Assignee", OTHER);
			TestUser caller = staff("Race New Assignee", "SALE", "SALES_MANAGER");
			String lead = (winnerSide ? pair.winner() : pair.waiting()).leadId();
			Map<String, Object> assignment = Map.of("assigneeUserId", caller.userId(), "expectedVersion", survey.version(lead));
			Callable<Result> answer = answering(caller, pair.caseId(), pair.waitingProof(), pair.winnerProof(), SAME);

			Answers answers = inOrder(leadHeld(lead), () -> api.post(leader, LEADS + "/" + lead + "/assign", assignment), answer);

			SurveyApiTestSupport.ok(answers.first());
			assertRefused(403, "CASE_NOT_ALLOWED", answers.second());
			assertEquals(List.of(OTHER), given(pair.caseId()));
			assertNull(proofRow(pair.waitingProof()).get("voided_at"));
		}
	}
}
