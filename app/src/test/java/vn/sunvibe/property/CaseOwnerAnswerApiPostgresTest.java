package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * A decision on a duplicate case says whether the two owners are one person when one of them is a landlord record
 * (property-create paper-owner spec 4.10, 5.2, 7.4), with the switch on. Needs Docker.
 */
class CaseOwnerAnswerApiPostgresTest extends CaseAnswerApiTestBase {

	private static final String NAME = "Phạm Văn Quyết Định";
	private static final String ANSWER_FIELD = "ownerAnswer";
	private static final String PASSPORT = "Compared with passport B1234567";

	@Override
	String phonePrefix() {
		return "0819";
	}

	private Map<String, Object> same(String caseId, String answerOrNull) {
		return decision(caseId, "SAME_ASSET", null, answerOrNull);
	}

	private void decidedSame(String caseId, String answerOrNull) throws Exception {
		SurveyApiTestSupport.ok(decideSame(caseId, answerOrNull));
	}

	// ==================== the question ====================

	@Test
	void decision_question_byRole() throws Exception {
		Asked asked = asked("Roles");
		Map<String, Object> body = same(asked.caseId(), OTHER);

		for (TestUser nobody : List.of(sale, owner())) {
			assertEquals(403, decide(nobody, asked.caseId(), body).status());
		}
		TestUser otherLeader = staff("Case Leader", "SALE_LEADER");
		assertDecisionRefused(403, "CASE_NOT_ALLOWED", otherLeader, asked.caseId(), body);
		assertDecisionRefused(403, "CASE_NOT_ALLOWED", otherLeader, asked.caseId(), same(asked.caseId(), null));
		assertEquals(0, accessRows(asked.leadId(), DENIED), "the role alone is no attempt on somebody's evidence");

		SurveyApiTestSupport.ok(decide(admin, asked.caseId(), body));
	}

	/** Where nobody has to be asked, a leader rules as before. */
	@Test
	void decision_withoutQuestion_leader_ok() throws Exception {
		Asked asked = asked("Leader");
		TestUser otherLeader = staff("Case Other Leader", "SALE_LEADER");

		SurveyApiTestSupport.ok(decide(otherLeader, asked.caseId(), decision(asked.caseId(), "DIFFERENT_ASSET", null, null)));
	}

	@Test
	void decision_withoutAnswer_400_staysOpen() throws Exception {
		Asked asked = asked("No Answer");

		assertDecisionRefused(400, "OWNER_ANSWER_REQUIRED", manager, asked.caseId(), same(asked.caseId(), null), ANSWER_FIELD);

		assertEquals("OPEN", caseRow(asked.caseId()).get("status"));
		decidedSame(asked.caseId(), OTHER);
	}

	/** An answer to nobody's question is refused, and the same decision without it goes through. */
	private void assertNoQuestion(String caseId, String outcome, String proceedingOrNull) throws Exception {
		assertDecisionRefused(400, "VALIDATION_FAILED", manager, caseId, decision(caseId, outcome, proceedingOrNull, SAME),
				ANSWER_FIELD);
		SurveyApiTestSupport.ok(decide(manager, caseId, decision(caseId, outcome, proceedingOrNull, null)));
		assertEquals(List.of(), answersOf(caseId));
	}

	@Test
	void ownerAnswer_withoutQuestion_400() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		assertNoQuestion(asked("Different Asset").caseId(), "DIFFERENT_ASSET", null);

		Home home = home("Equal Home");
		Passed equal = waiting("Equal", home.record(), 7200);
		assertNoQuestion(openCase(equal.leadId(), home), "SAME_ASSET", null);

		Home ofAccount = homeOfAccount("Accounts Home", owner());
		assertNoQuestion(openCase(ofAccount("Accounts", owner(), true).leadId(), ofAccount), "SAME_ASSET", null);

		Passed winner = selectedHouse("Unknown Winner");
		paper.waiting(intakeId(winner.leadId()), paper.record(recordPhone()));
		Passed loser = waiting("Unknown Loser", paper.record(recordPhone()), 7200);
		assertNoQuestion(paper.pairOpen(intakeId(loser.leadId()), intakeId(winner.leadId())), "SAME_ASSET",
				intakeId(winner.leadId()));

		assertNoQuestion(openCase(ofAccount("Unchecked", owner(), false).leadId(), home), "SAME_ASSET", null);
	}

	@Test
	void ownerAnswer_unknownValue_400() throws Exception {
		Asked asked = asked("Unknown Value");
		for (String value : List.of("MAYBE", "same_person", "", " SAME_PERSON")) {
			assertDecisionRefused(400, "VALIDATION_FAILED", manager, asked.caseId(), same(asked.caseId(), value), ANSWER_FIELD);
		}
	}

	// ==================== what is stored ====================

	@Test
	void decision_withAnswer_storesBoth() throws Exception {
		Asked asked = asked("Stored");
		String proofId = proofInForce(asked.leadId());

		Result answer = decideSame(asked.caseId(), SAME);

		assertEquals(200, answer.status(), answer.rawBody());
		assertEquals("DECIDED", answer.body().path("status").asString(), answer.rawBody());
		assertEquals(1, answer.body().path("version").asLong(), answer.rawBody());
		Map<String, Object> decided = caseRow(asked.caseId());
		assertEquals("SAME_ASSET", decided.get("outcome"));
		assertEquals(1, answersOf(asked.caseId()).size());
		Map<String, Object> stored = answersOf(asked.caseId()).getFirst();
		assertEquals(proofId, stored.get("waiting_proof_id"));
		assertEquals(asked.record(), stored.get("waiting_party_id"));
		assertNull(stored.get("waiting_user_id"));
		assertEquals(asked.home().record(), stored.get("other_party_id"));
		assertNull(stored.get("other_user_id"));
		assertEquals(SAME, stored.get("answer"));
		assertEquals(asked.home().record(), stored.get("target_party_id"));
		assertEquals("Compared both files", stored.get("basis"));
		assertEquals(manager.userId(), stored.get("answered_by_user_id"));
		assertEquals(decided.get("decided_at"), stored.get("answered_at"));
	}

	/** An open winner is whom its accepted evidence names, and stays so while a correction waits for its check. */
	@Test
	void decision_openWinner_namesItsAcceptedRecord() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed winner = selectedHouse("Open Winner");
		String record = paper.record(recordPhone());
		paper.accepted(intakeId(winner.leadId()), record, Instant.now().minusSeconds(14_400));
		paper.waiting(intakeId(winner.leadId()), record);
		Passed loser = waiting("Open Loser", paper.record(recordPhone()), 7200);
		String caseId = paper.pairOpen(intakeId(loser.leadId()), intakeId(winner.leadId()));
		Map<String, Object> body = decision(caseId, "SAME_ASSET", intakeId(winner.leadId()), null);

		assertDecisionRefused(400, "OWNER_ANSWER_REQUIRED", manager, caseId, body, ANSWER_FIELD);
		SurveyApiTestSupport.ok(decide(manager, caseId, with(body, ANSWER_FIELD, OTHER)));

		assertEquals(record, answersOf(caseId).getFirst().get("other_party_id"));
		assertNull(answersOf(caseId).getFirst().get("target_party_id"));
	}

	/** The basis is stored with the answer, and a note about a landlord holds no number of a document. */
	@Test
	void decision_basisWithIdentityNumber_400() throws Exception {
		Asked asked = asked("Basis");

		assertDecisionRefused(400, "VALIDATION_FAILED", manager, asked.caseId(), with(same(asked.caseId(), OTHER), "basis", PASSPORT),
				"basis");

		SurveyApiTestSupport.ok(decide(manager, asked.caseId(),
				with(decision(asked.caseId(), "DIFFERENT_ASSET", null, null), "basis", PASSPORT)));
		assertEquals(PASSPORT, caseRow(asked.caseId()).get("basis"));
	}

	@Test
	void decision_recordAndAccount_bothAnswers() throws Exception {
		TestUser account = owner();
		for (String answer : List.of(SAME, OTHER)) {
			Asked asked = askedAbout("Beside An Account " + answer, homeOfAccount("Account Home " + answer, account));

			decidedSame(asked.caseId(), answer);

			Map<String, Object> stored = answersOf(asked.caseId()).getFirst();
			assertEquals(answer, stored.get("answer"));
			assertEquals(account.userId(), stored.get("other_user_id"));
			assertNull(stored.get("target_party_id"), "nothing leads from a record to an account");
			assertWaits(asked.leadId());
		}
	}

	// ==================== who may answer ====================

	private Map<String, Object> deniedRow(String leadId) {
		return jdbc.queryForMap("select * from inventory_access_logs where lead_id = ? and action = ?", leadId, DENIED);
	}

	/** Refused twice, one row, and the case is as it was. */
	private void assertDenied(TestUser caller, String caseId, String leadId, String partyIdOrNull) throws Exception {
		assertDecisionRefused(403, "CASE_NOT_ALLOWED", caller, caseId, same(caseId, OTHER));
		assertDecisionRefused(403, "CASE_NOT_ALLOWED", caller, caseId, same(caseId, SAME));

		Map<String, Object> row = deniedRow(leadId);
		assertEquals(caller.userId(), row.get("user_id"));
		assertEquals(intakeId(leadId), row.get("intake_id"));
		assertEquals(partyIdOrNull, row.get("party_id"));
	}

	@Test
	void decision_excludedCaller_403_logged() throws Exception {
		TestUser creator = staff("Case Creator", "SALES_MANAGER");
		Asked ofWaiting = asked("Creator Waiting");
		createdBy(ofWaiting.record(), creator);
		assertDenied(creator, ofWaiting.caseId(), ofWaiting.leadId(), ofWaiting.record());

		Asked ofHome = asked("Creator Home");
		createdBy(ofHome.home().record(), creator);
		assertDenied(creator, ofHome.caseId(), ofHome.leadId(), ofHome.record());

		Home home = home("Creator Account Home");
		createdBy(home.record(), creator);
		Passed account = ofAccount("Creator Account", owner(), true);
		assertDenied(creator, openCase(account.leadId(), home), account.leadId(), null);
	}

	/** Who worked a side is refused before anybody knows whether there is a question; only an answer makes that an attempt. */
	@Test
	void decision_workerOfASide_loggedWithAnAnswerOnly() throws Exception {
		TestUser worker = staff("Case Worker", "SALES_MANAGER");
		Asked asked = asked("Worker");
		workedOn(asked.home().leadId(), worker);

		assertDecisionRefused(403, "CASE_NOT_ALLOWED", worker, asked.caseId(), same(asked.caseId(), null));
		assertEquals(0, accessRows(asked.leadId(), DENIED));
		assertDenied(worker, asked.caseId(), asked.leadId(), asked.record());
	}

	/** The refusal does not depend on its row. */
	@Test
	void decision_denialRowFails_refusedAllTheSame() throws Exception {
		TestUser creator = staff("Case Creator Too", "SALES_MANAGER");
		Asked asked = asked("Row Fails");
		createdBy(asked.record(), creator);

		whileLogFails(DENIED, () -> assertDecisionRefused(403, "CASE_NOT_ALLOWED", creator, asked.caseId(), same(asked.caseId(), OTHER)));

		assertEquals(0, accessRows(asked.leadId(), DENIED));
	}

	/**
	 * Pin (property-create paper-owner spec 5.2): for an answer and for the cancellation of either side, evidence that was refused
	 * says nothing of its side. Who made the record that it named has no part there.
	 */
	@Test
	void decision_creatorOfRefusedRecord_ok() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		TestUser creator = staff("Refused Creator", "SALES_MANAGER");
		Passed winner = selectedHouse("Refused Winner");
		String refused = paper.record(recordPhone());
		createdBy(refused, creator);
		paper.refuse(paper.waiting(intakeId(winner.leadId()), refused), "OTHER_PERSON", "NOT_ASKED", admin.userId());
		recorded(winner.leadId(), NAME, recordPhone());
		accepted(manager, winner.leadId());
		Passed loser = waiting("Refused Loser", paper.record(recordPhone()), 7200);
		String caseId = paper.pairOpen(intakeId(loser.leadId()), intakeId(winner.leadId()));

		SurveyApiTestSupport.ok(decide(creator, caseId, decision(caseId, "SAME_ASSET", intakeId(winner.leadId()), OTHER)));

		assertEquals(1, answersOf(caseId).size());
		paperCancelled(creator, winner.leadId());
	}

	/** Every acceptance of a side counts, not only the one in force: who made the older record may not cancel either. */
	@Test
	void cancel_byCreatorOfOlderEvidence_403() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		TestUser creator = staff("Older Creator", "SALES_MANAGER");
		Passed rival = selectedHouse("Older Rival");
		String older = paper.record(recordPhone());
		createdBy(older, creator);
		paper.accepted(intakeId(rival.leadId()), older, Instant.now().minusSeconds(14_400));
		paper.accepted(intakeId(rival.leadId()), paper.record(recordPhone()), Instant.now().minusSeconds(7200));
		Passed lead = house(unique("Older"));
		acceptedEvidence(lead, NAME, recordPhone());
		String caseId = paper.pairDecided(intakeId(lead.leadId()), intakeId(rival.leadId()));

		assertNothingStored(403, "CASE_NOT_ALLOWED", lead.leadId(),
				() -> cancelPaper(creator, lead.leadId(), cancellation(checkContextOk(creator, lead.leadId()))));

		jdbc.update("update inventory_duplicate_cases set outcome = 'DIFFERENT_ASSET', proceeding_intake_id = null where id = ?", caseId);
		paperCancelled(creator, lead.leadId());
	}

	// ==================== one home per decision ====================

	private void assertSecondHomeRefused(TestUser caller, String caseId, String answerOrNull, String... entries) throws Exception {
		Result answer = assertDecisionRefused(409, "INTAKE_STATE", caller, caseId, same(caseId, answerOrNull), entries);
		assertTrue(!answer.rawBody().contains("Record Holder"), answer.rawBody());
	}

	@Test
	void samePerson_secondHome_409_namesCase() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home first = home("Second Home Of Equal Owners");
		Passed equal = waiting("Equal Then Second", first.record(), 7200);
		String tied = paper.caseDecided(intakeId(equal.leadId()), first.propertyId());
		assertSecondHomeRefused(manager, openCase(equal.leadId(), home("Second Home A")), SAME, "case." + tied);

		Asked asked = asked("Same Then Second");
		paper.ruledSame(asked.caseId(), null);
		paper.answered(asked.caseId(), proofInForce(asked.leadId()), asked.home().owner(), SAME);
		String second = openCase(asked.leadId(), home("Second Home B"));
		assertSecondHomeRefused(manager, second, SAME, "case." + asked.caseId());

		TestUser worker = staff("Second Home Worker", "SALES_MANAGER");
		workedOn(asked.home().leadId(), worker);
		assertSecondHomeRefused(worker, second, SAME);
	}

	/** Two homes of the landlord themselves: the first ruling names the home, as between two accounts. */
	@Test
	void equalOwners_secondHome_409() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home first = home("Own First Home");
		Passed waiting = waiting("Own Two Homes", first.record(), 7200);
		String tied = paper.caseDecided(intakeId(waiting.leadId()), first.propertyId());
		assertSecondHomeRefused(manager, openCase(waiting.leadId(), homeOf(first.record(), "Own Second Home")), null, "case." + tied);

		TestUser account = owner();
		Home accountHome = homeOfAccount("Account First Home", account);
		Passed ofAccount = ofAccount("Account Two Homes", account, true);
		paper.caseDecided(intakeId(ofAccount.leadId()), accountHome.propertyId());
		assertSecondHomeRefused(manager, openCase(ofAccount.leadId(), homeOfAccount("Account Second Home", account)), null);
	}

	/** Beside a result of its lead an answer binds nothing, so the ruling names no home and the row waits for both. */
	@Test
	void samePerson_secondHomeOfACompletedRow_ok() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed before = house(unique("Result Before"));
		completedOnPaper(before, NAME, recordPhone());
		Passed later = newSurvey(before, "Result Later");
		selected(later.leadId(), later.spaceIds());
		Home first = home("Result First Home");
		paper.accepted(intakeId(later.leadId()), first.record(), Instant.now().minusSeconds(60));
		paper.caseDecided(intakeId(later.leadId()), first.propertyId());
		String second = openCase(later.leadId(), home("Result Second Home"));

		decidedSame(second, SAME);

		assertEquals(1, answersOf(second).size());
		assertWaits(later.leadId());
	}

	@Test
	void decision_besideAnOpenWinner_ok() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home first = home("Beside Open First Home");
		Passed waiting = waiting("Beside Open", first.record(), 7200);
		paper.caseDecided(intakeId(waiting.leadId()), first.propertyId());
		Passed winner = waiting("Beside Open Winner", paper.record(recordPhone()), 7200);
		String pair = paper.pairOpen(intakeId(waiting.leadId()), intakeId(winner.leadId()));

		SurveyApiTestSupport.ok(decide(manager, pair, decision(pair, "SAME_ASSET", intakeId(winner.leadId()), SAME)));

		assertEquals(1, answersOf(pair).size());
	}

	/** "Same person" binds the intake to this home, while evidence of its first landlord is in force again. */
	private Asked boundTo(String text) throws Exception {
		Asked asked = asked(text);
		paperOwners().ruledSame(asked.caseId(), null);
		paperOwners().answered(asked.caseId(), proofInForce(asked.leadId()), asked.home().owner(), SAME);
		return asked;
	}

	@Test
	void decision_otherPerson_besideABoundHome_ok() throws Exception {
		decidedSame(openCase(boundTo("Bound Then Other").leadId(), home("Bound Other Home")), OTHER);

		Asked bound = boundTo("Bound Then Same Home");
		String sameHome = paperOwners().caseOpen(intakeId(bound.leadId()), bound.home().propertyId(), "LINK_PLACE");
		decidedSame(sameHome, OTHER);
		assertEquals(OTHER, answersOf(sameHome).getFirst().get("answer"));
	}

	/**
	 * Whoever worked the other side of a decided pair may not cancel an acceptance (PL-17, cancel_byWorkerOfOtherSide_403).
	 * That covers answers too, because none is stored anywhere else.
	 */
	@Test
	void answer_countsOnlyOnADecidedCase() throws Exception {
		Asked open = asked("Counts Open");
		String proofId = proofInForce(open.leadId());
		assertAnswerRefused(409, "INTAKE_STATE", admin, open.caseId(), ownerAnswer(open.caseId(), proofId, null, OTHER));
		assertDecisionRefused(400, "VALIDATION_FAILED", manager, open.caseId(),
				decision(open.caseId(), "DIFFERENT_ASSET", null, OTHER), ANSWER_FIELD);
		SurveyApiTestSupport.ok(decide(manager, open.caseId(), decision(open.caseId(), "DIFFERENT_ASSET", null, null)));
		assertAnswerRefused(409, "INTAKE_STATE", admin, open.caseId(), ownerAnswer(open.caseId(), proofId, null, OTHER));
		ruledSame(asked("Counts Decided").caseId(), OTHER);

		assertEquals(List.of("DECIDED SAME_ASSET"), jdbc.queryForList("select distinct c.status || ' ' || coalesce(c.outcome, '-')"
				+ " from inventory_case_owner_answers a join inventory_duplicate_cases c on c.id = a.case_id", String.class));
	}

	// ==================== time and account ====================

	private void awaitWaiter() throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
		while (count("select count(*) from pg_stat_activity where wait_event_type = 'Lock' and datname = current_database()") < 1) {
			assertTrue(System.nanoTime() < deadline, "the decision never waited for the lead");
			Thread.sleep(10);
		}
	}

	/** Evidence that ends while the decision waits for the lead was not in force at the ruling, and disputes no home. */
	@Test
	void decision_timeAfterTheLocks() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Asked asked = asked("Time");
		String older = proofInForce(asked.leadId());
		Map<String, Object> body = same(asked.caseId(), null);
		Future<Result> late;
		try (Hold lead = new Hold("select id from owner_leads where id = ? for no key update", asked.leadId())) {
			late = executor.submit(() -> decide(manager, asked.caseId(), body));
			awaitWaiter();
			paper.accepted(intakeId(asked.leadId()), asked.home().record(), Instant.now().minusSeconds(60));
		}

		SurveyApiTestSupport.ok(late.get(60, TimeUnit.SECONDS));

		Object ended = jdbc.queryForMap("select voided_at from inventory_owner_proofs where id = ?", older).get("voided_at");
		assertTrue(time(ended).isBefore(time(caseRow(asked.caseId()).get("decided_at"))));
		assertNotDisputed(asked.home().leadId());
	}

	/** Nobody asks about an account that no manager has checked; its check makes the answer due, and disputes the home until then. */
	@Test
	void decision_waitingAccountUnchecked_noQuestion_dueAfterItsCheck() throws Exception {
		Home home = home("Unchecked Home");
		TestUser account = owner();
		Passed waiting = house(unique("Unchecked Account"));
		Issued issued = onAccountPath(() -> proved(waiting, account));
		String caseId = openCase(waiting.leadId(), home);
		assertDecisionRefused(400, "VALIDATION_FAILED", manager, caseId, same(caseId, OTHER), ANSWER_FIELD);

		decidedSame(caseId, null);

		assertNotDisputed(home.leadId());
		String phrase = onAccountPath(() -> started(manager, waiting.leadId()));
		assertEquals(204, onAccountPath(() -> enter(account, issued.requestId(), phrase)).status());
		assertDisputed(home.leadId());
		paperOwners().answered(caseId, (String) evidenceInForce(waiting.leadId()).get("id"), home.owner(), SAME);
		assertNotDisputed(home.leadId());
	}
}
