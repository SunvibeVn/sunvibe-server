package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * What a landlord takes back, and what a manager corrects, which stops a home the same way, against each command it can meet
 * (property-create paper-owner spec 6.1, 6.3). Another connection holds the row both commands need; they queue behind it in a
 * known order, so each race has one outcome. Needs Docker.
 */
class LandlordWithdrawalConcurrencyPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Cùng Lúc";
	private static final String NO_GOOD_EVIDENCE = "OWNER_PROOF_REQUIRED";

	@Override
	String phonePrefix() {
		return "0792";
	}

	// ==================== the queue ====================

	private Hold leadHeld(String leadId) throws Exception {
		return new Hold("select id from owner_leads where id = ? for no key update", leadId);
	}

	private Hold recordHeld(Object recordId) throws Exception {
		return new Hold("select id from landlord_parties where id = ? for no key update", recordId);
	}

	private Hold caseHeld(String caseId) throws Exception {
		return new Hold("select id from inventory_duplicate_cases where id = ? for no key update", caseId);
	}

	private record Answers(Result first, Result second) {
	}

	/** Both wait behind the held row in this order; then it lets go. */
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

	/** What the stop and the other command answered, whichever of them came first. */
	private record Outcome(Result stop, Result other) {
	}

	private Outcome race(Hold held, boolean stopFirst, Callable<Result> stop, Callable<Result> other) throws Exception {
		Answers answers = inOrder(held, stopFirst ? stop : other, stopFirst ? other : stop);
		return stopFirst ? new Outcome(answers.first(), answers.second()) : new Outcome(answers.second(), answers.first());
	}

	// ==================== the commands, with what their callers read before the race ====================

	private Callable<Result> withdrawing(TestUser caller, String leadId) throws Exception {
		Map<String, Object> body = withdrawal(versionOf(caller, leadId));
		return () -> withdrawLandlord(caller, leadId, body);
	}

	/** By somebody who has read the block once more after the next change of it. */
	private Callable<Result> withdrawingAfterOneChange(TestUser caller, String leadId) throws Exception {
		Map<String, Object> body = withdrawal(versionOf(caller, leadId) + 1);
		return () -> withdrawLandlord(caller, leadId, body);
	}

	private Callable<Result> stoppingAll(TestUser caller, String leadId, String proofId) throws Exception {
		Map<String, Object> body = landlordStop(proofId, versionOf(caller, leadId));
		return () -> withdrawLandlord(caller, leadId, body);
	}

	/** The checker meets the landlord when it is sent, so a stop that is waiting by then still has to be the later one. */
	private Callable<Result> accepting(TestUser checker, String leadId) throws Exception {
		Map<String, Object> body = meeting(checkContextOk(checker, leadId));
		return () -> accept(checker, leadId, with(body, "contactedAt", Instant.now().toString()));
	}

	private Callable<Result> completing(String leadId) throws Exception {
		Long version = versionOf(sale, leadId);
		String hash = previewOk(leadId).path("previewHash").asString();
		return () -> complete(sale, leadId, version, hash);
	}

	private Callable<Result> restoring(String leadId) throws Exception {
		Map<String, Object> body = Map.of("expectedVersion", versionOf(sale, leadId));
		return () -> api.post(sale, base(leadId) + "/restoration", body);
	}

	/** The accepted evidence of this lead, corrected by a manager who read it now. */
	private Callable<Result> correcting(String leadId) throws Exception {
		Map<String, Object> body = correction(leadId);
		return () -> correct(admin, leadId, body);
	}

	/** By somebody who has read the block once more after the next change of it. */
	private Callable<Result> correctingAfterOneChange(String leadId) throws Exception {
		Map<String, Object> body = correction(leadId);
		return () -> correct(admin, leadId, with(body, "expectedVersion", (Long) body.get("expectedVersion") + 1));
	}

	private String waiting(String text) throws Exception {
		String lead = selectedHouse(text).leadId();
		recorded(lead, NAME, recordPhone());
		return lead;
	}

	/** Accepted evidence of this landlord and all that a completion of a new home needs. */
	private String ready(String text, String phone) throws Exception {
		Passed passed = house(unique(text));
		acceptedEvidence(passed, NAME, phone);
		readyToComplete(passed);
		return passed.leadId();
	}

	private int homes() {
		return count("select count(*) from properties");
	}

	private Instant timeOf(Object timestamp) {
		return ((Timestamp) timestamp).toInstant();
	}

	// ==================== a withdrawal, on the same lead ====================

	@Test
	void withdrawal_vsAccept_bothOrders() throws Exception {
		String withdrawn = waiting("Race Withdrawal Accept");
		Object proof = proofInForce(withdrawn);
		Answers withdrawnFirst = inOrder(leadHeld(withdrawn), withdrawing(sale, withdrawn), accepting(manager, withdrawn));
		SurveyApiTestSupport.ok(withdrawnFirst.first());
		assertRefused(409, "INTAKE_STATE", withdrawnFirst.second());
		assertEquals("REQUIRED", proofRow(proof).get("owner_check"));

		String accepted = waiting("Race Withdrawal Accept Too");
		Object ended = proofInForce(accepted);
		Answers acceptedFirst = inOrder(leadHeld(accepted), accepting(manager, accepted), withdrawingAfterOneChange(sale, accepted));
		SurveyApiTestSupport.ok(acceptedFirst.first());
		SurveyApiTestSupport.ok(acceptedFirst.second());
		Map<String, Object> row = proofRow(ended);
		assertEquals("DONE", row.get("owner_check"));
		assertNotNull(row.get("withdrawn_at"));
		assertTrue(timeOf(row.get("withdrawn_at")).isAfter(timeOf(row.get("owner_check_at"))), row.toString());
		assertPaperState("WITHDRAWN", accepted);
	}

	@Test
	void withdrawal_vsCompletion_bothOrders() throws Exception {
		String withdrawn = ready("Race Withdrawal Completion", recordPhone());
		int before = homes();
		Answers withdrawnFirst = inOrder(leadHeld(withdrawn), withdrawing(sale, withdrawn), completing(withdrawn));
		SurveyApiTestSupport.ok(withdrawnFirst.first());
		assertRefused(409, NO_GOOD_EVIDENCE, withdrawnFirst.second());
		assertEquals(before, homes());
		assertEquals("DRAFT", intakeRow(withdrawn).get("status"));
		assertEquals(List.of(), suspensionsInHistory(withdrawn));

		String completed = ready("Race Withdrawal Completion Too", recordPhone());
		Answers completedFirst = inOrder(leadHeld(completed), completing(completed), withdrawingAfterOneChange(sale, completed));
		SurveyApiTestSupport.ok(completedFirst.first());
		SurveyApiTestSupport.ok(completedFirst.second());
		assertTrue(completedFirst.second().body().path("resultStopped").asBoolean(), completedFirst.second().rawBody());
		assertEquals("COMPLETED", intakeRow(completed).get("status"));
		assertFalse(usable(completed));
		assertEquals(1, suspensionsInHistory(completed).size());
	}

	/** Whoever lost the lead while their command waited stores nothing. */
	@Test
	void withdrawal_vsReassignment() throws Exception {
		String reassigned = waiting("Race Withdrawal Reassignment");
		List<Object> before = storedOf(reassigned);
		Answers reassignedFirst = inOrder(leadHeld(reassigned), reassigning(reassigned), withdrawing(sale, reassigned));
		SurveyApiTestSupport.ok(reassignedFirst.first());
		assertRefused(404, "NOT_FOUND", reassignedFirst.second());
		assertEquals(before, storedOf(reassigned));
		assertEquals(List.of(), withdrawalsOf(reassigned));

		String withdrawn = waiting("Race Withdrawal Reassignment Too");
		Answers withdrawnFirst = inOrder(leadHeld(withdrawn), withdrawing(sale, withdrawn), reassigning(withdrawn));
		SurveyApiTestSupport.ok(withdrawnFirst.first());
		SurveyApiTestSupport.ok(withdrawnFirst.second());
		assertEquals(sale.userId(), withdrawalsOf(withdrawn).getFirst().get("recorded_by_user_id"));
	}

	private Callable<Result> reassigning(String leadId) throws Exception {
		Map<String, Object> body = Map.of("assigneeUserId", otherSale.userId(), "expectedVersion", survey.version(leadId));
		return () -> api.post(leader, LEADS + "/" + leadId + "/assign", body);
	}

	/** A decision asks whether evidence was in force when it ruled, by its time: whichever of the two came later has the later one. */
	@Test
	void withdrawal_vsDecisionOnTheSameLead() throws Exception {
		for (boolean withdrawnFirst : List.of(true, false)) {
			String lead = waiting("Race Withdrawal Decision " + withdrawnFirst);
			accepted(manager, lead);
			String rival = waiting("Race Withdrawal Decision Rival " + withdrawnFirst);
			accepted(manager, rival);
			Object proof = proofInForce(lead);
			String caseId = paperOwners().pairOpen(intakeId(lead), intakeId(rival));
			Map<String, Object> ruling = Map.of("outcome", "DIFFERENT_ASSET", "basis", "Checked both files", "expectedVersion", 0);

			Outcome outcome = race(leadHeld(lead), withdrawnFirst, withdrawing(sale, lead),
					() -> api.post(manager, CASES + "/" + caseId + "/decision", ruling));

			SurveyApiTestSupport.ok(outcome.stop());
			Map<String, Object> stored = jdbc.queryForMap("select * from inventory_duplicate_cases where id = ?", caseId);
			if (withdrawnFirst) {
				assertRefused(409, "CONCURRENT_MODIFICATION", outcome.other());
				assertEquals("CLOSED", stored.get("status"));
				assertNull(stored.get("decided_at"));
			} else {
				SurveyApiTestSupport.ok(outcome.other());
				assertEquals("DECIDED", stored.get("status"));
				assertTrue(timeOf(proofRow(proof).get("withdrawn_at")).isAfter(timeOf(stored.get("decided_at"))), stored.toString());
			}
		}
	}

	// ==================== a withdrawal, on another lead of the home ====================

	/** The landlord withdrew the home here and is back with new evidence that waits, while the other lead goes on. */
	private TwoLeads backOnTheSecond(String text) throws Exception {
		TwoLeads home = twoLeadsOneHome(text, Instant.now().minusSeconds(7200));
		homeWithdrawn(sale, home.second().leadId());
		recorded(home.second().leadId(), NAME, home.phone());
		return home;
	}

	@Test
	void withdrawal_vsAcceptOnAnotherLead_bothOrders() throws Exception {
		for (boolean stopFirst : List.of(true, false)) {
			TwoLeads home = backOnTheSecond("Race Stop Accept " + stopFirst);
			String back = home.second().leadId();

			Outcome outcome = race(recordHeld(home.party()), stopFirst, withdrawing(sale, home.first().leadId()), accepting(manager, back));

			SurveyApiTestSupport.ok(outcome.stop());
			if (stopFirst) {
				assertRefused(400, "PAPER_CHECK_INCOMPLETE", outcome.other());
				assertEquals("REQUIRED", evidenceInForce(back).get("owner_check"));
			} else {
				SurveyApiTestSupport.ok(outcome.other());
				assertRefused(409, NO_GOOD_EVIDENCE, sendRestoration(back));
			}
			assertFalse(usable(back));
		}
	}

	/** The landlord comes back on the other lead, so this lead's result goes on: its evidence is not recorded over any more. */
	@Test
	void record_vsAcceptOnAnotherLead_bothOrders() throws Exception {
		for (boolean recordedFirst : List.of(true, false)) {
			TwoLeads home = backOnTheSecond("Race Record Accept " + recordedFirst);
			String here = home.first().leadId();
			Map<String, Object> body = evidence(NAME, home.phone(), versionOf(sale, here));
			Callable<Result> recording = () -> record(sale, here, body);
			Callable<Result> check = accepting(manager, home.second().leadId());

			Answers answers = inOrder(recordHeld(home.party()), recordedFirst ? recording : check, recordedFirst ? check : recording);

			SurveyApiTestSupport.ok(answers.first());
			if (recordedFirst) {
				SurveyApiTestSupport.ok(answers.second());
				assertEquals("REQUIRED", evidenceInForce(here).get("owner_check"));
			} else {
				assertRefused(409, "LANDLORD_ALREADY_CHECKED", answers.second());
				assertEquals(home.firstProof(), proofInForce(here));
				assertPaperState("CHECKED", here);
			}
		}
	}

	@Test
	void withdrawal_vsRestorationOnAnotherLead_bothOrders() throws Exception {
		for (boolean stopFirst : List.of(true, false)) {
			TwoLeads home = backOnTheSecond("Race Stop Restoration " + stopFirst);
			String back = home.second().leadId();
			acceptedRightNow(manager, back);
			Object named = intakeRow(back).get("proof_id");

			Outcome outcome = race(recordHeld(home.party()), stopFirst, withdrawing(sale, home.first().leadId()), restoring(back));

			SurveyApiTestSupport.ok(outcome.stop());
			if (stopFirst) {
				assertRefused(409, NO_GOOD_EVIDENCE, outcome.other());
				assertEquals(named, intakeRow(back).get("proof_id"));
			} else {
				SurveyApiTestSupport.ok(outcome.other());
				assertEquals(proofInForce(back), intakeRow(back).get("proof_id"));
			}
			assertFalse(usable(back));
		}
	}

	@Test
	void withdrawal_vsLinkOnAnotherLead_bothOrders() throws Exception {
		for (boolean stopFirst : List.of(true, false)) {
			String phone = recordPhone();
			Passed first = house(unique("Race Stop Link " + stopFirst));
			String home = completedOnPaper(first, NAME, phone).path("propertyId").asString();
			Passed second = house(streetOf(home));
			acceptedEvidence(second, NAME, phone);
			readyToLink(second, home);

			Outcome outcome = race(recordHeld(partyOf(first.leadId())), stopFirst, withdrawing(sale, first.leadId()),
					completing(second.leadId()));

			SurveyApiTestSupport.ok(outcome.stop());
			if (stopFirst) {
				assertRefused(409, NO_GOOD_EVIDENCE, outcome.other());
				assertNull(intakeRow(second.leadId()).get("result_property_id"));
			} else {
				SurveyApiTestSupport.ok(outcome.other());
				assertEquals(home, intakeRow(second.leadId()).get("result_property_id"));
			}
			assertFalse(usable(second.leadId()));
		}
	}

	// ==================== a correction ====================

	/** Corrected evidence is over, so a completion behind it finds none that was checked. */
	@Test
	void correction_vsCompletion_bothOrders() throws Exception {
		String corrected = ready("Race Correction Completion", recordPhone());
		Object ended = proofInForce(corrected);
		int before = homes();
		Answers correctedFirst = inOrder(leadHeld(corrected), correcting(corrected), completing(corrected));
		SurveyApiTestSupport.ok(correctedFirst.first());
		assertRefused(409, NO_GOOD_EVIDENCE, correctedFirst.second());
		assertEquals(before, homes());
		assertNotNull(proofRow(ended).get("corrected_at"));
		assertPaperState("CHECK_REQUIRED", corrected);

		String completed = ready("Race Correction Completion Too", recordPhone());
		Object named = proofInForce(completed);
		Answers completedFirst = inOrder(leadHeld(completed), completing(completed), correctingAfterOneChange(completed));
		SurveyApiTestSupport.ok(completedFirst.first());
		SurveyApiTestSupport.ok(completedFirst.second());
		assertEquals("COMPLETED", intakeRow(completed).get("status"));
		assertEquals(named, intakeRow(completed).get("proof_id"));
		assertNotNull(proofRow(named).get("corrected_at"));
		assertEquals(List.of("UNVERIFIED"), List.copyOf(ownersOf(partyOf(completed)).values()));
		assertFalse(usable(completed));
	}

	@Test
	void correction_vsAcceptOnAnotherLead_bothOrders() throws Exception {
		for (boolean stopFirst : List.of(true, false)) {
			TwoLeads home = backOnTheSecond("Race Correction Accept " + stopFirst);
			String back = home.second().leadId();

			Outcome outcome = race(recordHeld(home.party()), stopFirst, correcting(home.first().leadId()), accepting(manager, back));

			SurveyApiTestSupport.ok(outcome.stop());
			if (stopFirst) {
				assertRefused(400, "PAPER_CHECK_INCOMPLETE", outcome.other());
				assertEquals("REQUIRED", evidenceInForce(back).get("owner_check"));
			} else {
				SurveyApiTestSupport.ok(outcome.other());
				assertRefused(409, NO_GOOD_EVIDENCE, sendRestoration(back));
			}
			assertFalse(usable(back));
		}
	}

	@Test
	void correction_vsRestorationOnAnotherLead_bothOrders() throws Exception {
		for (boolean stopFirst : List.of(true, false)) {
			TwoLeads home = backOnTheSecond("Race Correction Restoration " + stopFirst);
			String back = home.second().leadId();
			acceptedRightNow(manager, back);
			Object named = intakeRow(back).get("proof_id");

			Outcome outcome = race(recordHeld(home.party()), stopFirst, correcting(home.first().leadId()), restoring(back));

			SurveyApiTestSupport.ok(outcome.stop());
			if (stopFirst) {
				assertRefused(409, NO_GOOD_EVIDENCE, outcome.other());
				assertEquals(named, intakeRow(back).get("proof_id"));
			} else {
				SurveyApiTestSupport.ok(outcome.other());
				assertEquals(proofInForce(back), intakeRow(back).get("proof_id"));
			}
			assertEquals(Map.of(home.home(), "UNVERIFIED"), ownersOf(home.party()));
			assertFalse(usable(back));
		}
	}

	@Test
	void correction_vsLinkOnAnotherLead_bothOrders() throws Exception {
		for (boolean stopFirst : List.of(true, false)) {
			String phone = recordPhone();
			Passed first = house(unique("Race Correction Link " + stopFirst));
			String home = completedOnPaper(first, NAME, phone).path("propertyId").asString();
			Passed second = house(streetOf(home));
			acceptedEvidence(second, NAME, phone);
			readyToLink(second, home);

			Outcome outcome = race(recordHeld(partyOf(first.leadId())), stopFirst, correcting(first.leadId()),
					completing(second.leadId()));

			SurveyApiTestSupport.ok(outcome.stop());
			if (stopFirst) {
				assertRefused(409, NO_GOOD_EVIDENCE, outcome.other());
				assertNull(intakeRow(second.leadId()).get("result_property_id"));
			} else {
				SurveyApiTestSupport.ok(outcome.other());
				assertEquals(home, intakeRow(second.leadId()).get("result_property_id"));
			}
			assertFalse(usable(second.leadId()));
		}
	}

	// ==================== an account that had confirmed the lead stops its result ====================

	/** A lead with a result on paper that an account confirmed before, that account's withdrawal, and the landlord. */
	private record Leaving(String leadId, String home, String party, String phone, Callable<Result> withdrawal) {
	}

	private Leaving leaving(String text) throws Exception {
		Passed passed = house(unique(text));
		TestUser account = owner();
		Issued issued = onAccountPath(() -> proved(passed, account));
		String phone = recordPhone();
		recorded(passed.leadId(), NAME, phone);
		accepted(manager, passed.leadId());
		readyToComplete(passed);
		String home = completed(passed.leadId()).path("propertyId").asString();
		return new Leaving(passed.leadId(), home, partyOf(passed.leadId()), phone, leaves(account, issued.requestId()));
	}

	private Callable<Result> leaves(TestUser account, String requestId) {
		return () -> withdraw(account, requestId, passwordOf(account));
	}

	/** Another lead of the landlord with accepted evidence, ready to be linked to the home. */
	private String readyToBeLinked(Leaving lead) throws Exception {
		Passed second = house(streetOf(lead.home()));
		acceptedEvidence(second, NAME, lead.phone());
		readyToLink(second, lead.home());
		return second.leadId();
	}

	/** The same with a result of its own, which the landlord withdrew there; new evidence of them waits. */
	private String backElsewhere(Leaving lead) throws Exception {
		String second = readyToBeLinked(lead);
		completed(second);
		homeWithdrawn(sale, second);
		recorded(second, NAME, lead.phone());
		return second;
	}

	private void assertLeft(Result answer) {
		assertEquals(204, answer.status(), answer.rawBody());
	}

	private static void assertNoDeadlock(CapturedOutput output) {
		assertFalse(output.getAll().contains("40P01"));
		assertFalse(output.getAll().contains("deadlock detected"));
	}

	@Test
	void accountsStop_vsRestoration_bothOrders() throws Exception {
		for (boolean stopFirst : List.of(true, false)) {
			Leaving lead = leaving("Race Account Restoration " + stopFirst);
			homeWithdrawn(sale, lead.leadId());
			recorded(lead.leadId(), NAME, lead.phone());
			acceptedRightNow(manager, lead.leadId());
			String accepted = proofInForce(lead.leadId());
			Map<String, Object> row = intakeRow(lead.leadId());

			Outcome outcome = race(leadHeld(lead.leadId()), stopFirst, lead.withdrawal(), restoring(lead.leadId()));

			assertLeft(outcome.stop());
			if (stopFirst) {
				assertRefused(409, NO_GOOD_EVIDENCE, outcome.other());
				assertEquals(row, intakeRow(lead.leadId()));
			} else {
				SurveyApiTestSupport.ok(outcome.other());
				assertEquals(accepted, intakeRow(lead.leadId()).get("proof_id"));
				assertNotNull(proofRow(accepted).get("withdrawn_at"));
			}
			assertPaperState("PROPERTY_PAUSED", lead.leadId());
			assertFalse(usable(lead.leadId()));
		}
	}

	@Test
	void accountsStop_vsAcceptOnAnotherLead_bothOrders() throws Exception {
		for (boolean stopFirst : List.of(true, false)) {
			Leaving lead = leaving("Race Account Accept " + stopFirst);
			String back = backElsewhere(lead);

			Outcome outcome = race(recordHeld(lead.party()), stopFirst, lead.withdrawal(), accepting(manager, back));

			assertLeft(outcome.stop());
			if (stopFirst) {
				assertRefused(400, "PAPER_CHECK_INCOMPLETE", outcome.other());
				assertEquals("REQUIRED", evidenceInForce(back).get("owner_check"));
			} else {
				SurveyApiTestSupport.ok(outcome.other());
				assertRefused(409, NO_GOOD_EVIDENCE, sendRestoration(back));
			}
			assertFalse(usable(back));
			assertFalse(usable(lead.leadId()));
		}
	}

	@Test
	void accountsStop_vsLinkOnAnotherLead_bothOrders() throws Exception {
		for (boolean stopFirst : List.of(true, false)) {
			Leaving lead = leaving("Race Account Link " + stopFirst);
			String linking = readyToBeLinked(lead);

			Outcome outcome = race(recordHeld(lead.party()), stopFirst, lead.withdrawal(), completing(linking));

			assertLeft(outcome.stop());
			if (stopFirst) {
				assertRefused(409, NO_GOOD_EVIDENCE, outcome.other());
				assertNull(intakeRow(linking).get("result_property_id"));
			} else {
				SurveyApiTestSupport.ok(outcome.other());
				assertEquals(lead.home(), intakeRow(linking).get("result_property_id"));
			}
			assertFalse(usable(linking));
		}
	}

	@Test
	void accountsStop_vsRestorationOnAnotherLead_bothOrders() throws Exception {
		for (boolean stopFirst : List.of(true, false)) {
			Leaving lead = leaving("Race Account Restoration Elsewhere " + stopFirst);
			String back = backElsewhere(lead);
			acceptedRightNow(manager, back);
			Object named = intakeRow(back).get("proof_id");

			Outcome outcome = race(recordHeld(lead.party()), stopFirst, lead.withdrawal(), restoring(back));

			assertLeft(outcome.stop());
			if (stopFirst) {
				assertRefused(409, NO_GOOD_EVIDENCE, outcome.other());
				assertEquals(named, intakeRow(back).get("proof_id"));
			} else {
				SurveyApiTestSupport.ok(outcome.other());
				assertEquals(proofInForce(back), intakeRow(back).get("proof_id"));
			}
			assertFalse(usable(back));
		}
	}

	/**
	 * Each of the two accounts confirmed one of the two results, and both hold the lead side by side. The one whose own row is
	 * the later of the two takes the earlier one first like the other, so nobody waits in a circle. The results of accounts are
	 * turned into the record's: no road of commands makes both.
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void accountsStop_twoAccounts_noDeadlock(CapturedOutput output) throws Exception {
		TestUser one = owner();
		Passed first = house(unique("Race Two Accounts"));
		onAccountPath(() -> createdHouse(first, one));
		Map<String, Object> firstRow = intakeRow(first.leadId());
		TestUser other = owner();
		Map<String, Object> secondRow = intakeRow(oneMoreResult(first, one).leadId());
		confirmedBy(other, (String) secondRow.get("proof_id"));
		assertTrue(firstRow.get("id").toString().compareTo(secondRow.get("id").toString()) < 0);
		String record = paperOwners().record(recordPhone());
		List<String> evidence = new ArrayList<>();
		List<String> requests = new ArrayList<>();
		for (Map<String, Object> row : List.of(firstRow, secondRow)) {
			requests.add((String) proofRow(row.get("proof_id")).get("request_id"));
			evidence.add(paperOwners().paperResultOn((String) row.get("id"), record, Instant.now().minusSeconds(3600)));
		}

		Answers answers = inOrder(new Hold("select id from inventory_intakes where id = ? for no key update", firstRow.get("id")),
				leaves(one, requests.getFirst()), leaves(other, requests.getLast()));

		assertLeft(answers.first());
		assertLeft(answers.second());
		assertNoDeadlock(output);
		List<Object> words = List.of(firstRow, secondRow).stream()
				.map(row -> proofRow(row.get("proof_id")).get("withdrawn_at")).toList();
		Object later = words.stream().map(Timestamp.class::cast).max(Timestamp::compareTo).orElseThrow();
		assertNotEquals(words.getFirst(), words.getLast());
		assertEquals(List.of(later, later), evidence.stream().map(id -> proofRow(id).get("withdrawn_at")).toList());
	}

	/**
	 * Staff wait for the case and then need the landlord; the account ends a confirmation that still stands, which closes the
	 * case, and stops a result of the same landlord. It waits for the case and holds no record meanwhile.
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void accountsStop_vsWithdrawal_twoLeadsOneCase_noDeadlock(CapturedOutput output) throws Exception {
		TestUser account = owner();
		Passed first = house(unique("Race Account Case"));
		onAccountPath(() -> createdHouse(first, account));
		String result = intakeId(first.leadId());
		Passed later = newSurvey(first, "Race Account Case Later");
		Issued issued = onAccountPath(() -> proved(later, account));
		String phone = recordPhone();
		String elsewhere = ready("Race Account Case Elsewhere", phone);
		String record = partyOf(elsewhere);
		String evidence = paperOwners().paperResultOn(result, record, Instant.now().minusSeconds(3600));
		String caseId = paperOwners().pairOpen(intakeId(later.leadId()), intakeId(elsewhere));

		Answers answers = inOrder(caseHeld(caseId), withdrawing(sale, elsewhere), leaves(account, issued.requestId()));

		SurveyApiTestSupport.ok(answers.first());
		assertLeft(answers.second());
		assertNoDeadlock(output);
		assertPaperState("WITHDRAWN", elsewhere);
		assertNotNull(proofRow(evidence).get("withdrawn_at"));
		assertEquals("DRAFT", intakeRow(later.leadId()).get("status"));
		assertEquals("CLOSED", jdbc.queryForObject("select status from inventory_duplicate_cases where id = ?", String.class, caseId));
	}

	// ==================== every home of the landlord ====================

	/** Whoever stops everything has read how many homes that takes; a home completed meanwhile is one more. */
	@Test
	void stopAll_vsCompletion_bothOrders() throws Exception {
		for (boolean stopFirst : List.of(true, false)) {
			String phone = recordPhone();
			Passed first = house(unique("Race Stop All " + stopFirst));
			completedOnPaper(first, NAME, phone);
			String here = first.leadId();
			String elsewhere = ready("Race Stop All Elsewhere " + stopFirst, phone);
			String record = partyOf(here);
			String proof = (String) intakeRow(here).get("proof_id");
			int before = homes();

			Outcome outcome = race(recordHeld(record), stopFirst, stoppingAll(leader, here, proof), completing(elsewhere));

			if (stopFirst) {
				SurveyApiTestSupport.ok(outcome.stop());
				assertRefused(409, NO_GOOD_EVIDENCE, outcome.other());
				assertEquals(before, homes());
				assertEquals("OWNER_CONFIRMED", intakeRow(elsewhere).get("status"));
			} else {
				SurveyApiTestSupport.ok(outcome.other());
				assertRefused(409, "AFFECTED_PROPERTIES_CHANGED", outcome.stop());
				assertEquals(0, party(record).get("stops"));
				everyHomeStopped(leader, here, proof);
				assertFalse(usable(elsewhere));
			}
		}
	}

	@Test
	void stopAll_vsRestoration_bothOrders() throws Exception {
		for (boolean stopFirst : List.of(true, false)) {
			TwoLeads home = backOnTheSecond("Race Stop All Restoration " + stopFirst);
			String back = home.second().leadId();
			acceptedRightNow(manager, back);
			Object named = intakeRow(back).get("proof_id");

			Outcome outcome = race(recordHeld(home.party()), stopFirst,
					stoppingAll(leader, home.first().leadId(), home.firstProof()), restoring(back));

			SurveyApiTestSupport.ok(outcome.stop());
			if (stopFirst) {
				assertRefused(409, NO_GOOD_EVIDENCE, outcome.other());
				assertEquals(named, intakeRow(back).get("proof_id"));
			} else {
				SurveyApiTestSupport.ok(outcome.other());
			}
			assertEquals(1, party(home.party()).get("stops"));
			assertPaperState("STOPPED", back);
			assertFalse(usable(back));
		}
	}

	/** Both read the stopped record: a stop that comes second finds another one, an acceptance that its evidence died with the stop. */
	@Test
	void stopAll_vsAcceptOnAnotherLead_bothOrders() throws Exception {
		for (boolean stopFirst : List.of(true, false)) {
			TwoLeads home = twoLeadsOneHome("Race Stop All Accept " + stopFirst, Instant.now().minusSeconds(7200));
			everyHomeStopped(leader, home.first().leadId(), home.firstProof());
			String back = home.second().leadId();
			recorded(back, NAME, home.phone());

			Outcome outcome = race(recordHeld(home.party()), stopFirst,
					stoppingAll(leader, home.first().leadId(), home.firstProof()), accepting(manager, back));

			SurveyApiTestSupport.ok(stopFirst ? outcome.stop() : outcome.other());
			if (stopFirst) {
				assertRefused(409, "INTAKE_STATE", outcome.other());
			} else {
				assertRefused(409, "CONCURRENT_MODIFICATION", outcome.stop());
			}
			assertEquals(stopFirst ? 2 : 1, party(home.party()).get("stops"));
			assertEquals(stopFirst ? "STOPPED" : "ACTIVE", party(home.party()).get("state"));
		}
	}

	@Test
	void stopAll_twice_atOnce() throws Exception {
		TwoLeads home = twoLeadsOneHome("Race Stop All Twice", Instant.now().minusSeconds(7200));

		Answers answers = inOrder(recordHeld(home.party()), stoppingAll(leader, home.first().leadId(), home.firstProof()),
				stoppingAll(manager, home.second().leadId(), home.secondProof()));

		SurveyApiTestSupport.ok(answers.first());
		assertRefused(409, "CONCURRENT_MODIFICATION", answers.second());
		assertEquals(1, party(home.party()).get("stops"));
		assertEquals(1, historyOf(home.party()).stream().filter("STOPPED"::equals).count());
	}

	// ==================== one undecided case between two leads of one landlord ====================

	/** The rooms of the second lead rest on evidence from before a stop, those of the first on evidence after it. */
	private record CaseBetween(String first, Passed second, String caseId) {
	}

	private CaseBetween caseBetween(String text) throws Exception {
		String phone = recordPhone();
		Passed second = fixture.parts(leader, sale, "WHOLE_BUILDING", unique(text + " Rooms"), "P101", "P102");
		acceptedEvidence(second, NAME, phone);
		paperOwners().stopAll(partyOf(second.leadId()));
		Passed first = house(unique(text));
		selected(first.leadId(), first.spaceIds());
		recorded(first.leadId(), NAME, phone);
		acceptedRightNow(manager, first.leadId());
		readyToComplete(first);
		assertEquals(partyOf(first.leadId()), partyOf(second.leadId()));
		return new CaseBetween(first.leadId(), second, paperOwners().pairOpen(intakeId(second.leadId()), intakeId(first.leadId())));
	}

	/**
	 * Other rooms are selected on the second lead, which closes the case and then asks for the record; the command on the first
	 * lead needs both too. It waits for the case and holds no record meanwhile.
	 */
	private Result behindASelection(CaseBetween between, Callable<Result> command, CapturedOutput output) throws Exception {
		Passed second = between.second();
		Long version = versionOf(sale, second.leadId());

		Answers answers = inOrder(caseHeld(between.caseId()),
				() -> select(sale, second.leadId(), List.of(second.spaceIds().getFirst()), version), command);

		SurveyApiTestSupport.ok(answers.first());
		assertFalse(output.getAll().contains("40P01"));
		assertFalse(output.getAll().contains("deadlock detected"));
		assertEquals("CLOSED", jdbc.queryForObject("select status from inventory_duplicate_cases where id = ?", String.class,
				between.caseId()));
		return answers.second();
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void withdrawal_vsSelection_twoLeadsOneLandlord_noDeadlock(CapturedOutput output) throws Exception {
		CaseBetween between = caseBetween("Race Case Withdrawal");

		SurveyApiTestSupport.ok(behindASelection(between, withdrawing(sale, between.first()), output));

		assertPaperState("WITHDRAWN", between.first());
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void cancel_vsSelection_twoLeadsOneLandlord_noDeadlock(CapturedOutput output) throws Exception {
		CaseBetween between = caseBetween("Race Case Cancel");
		Object proof = proofInForce(between.first());
		Map<String, Object> body = cancellation(checkContextOk(manager, between.first()));

		SurveyApiTestSupport.ok(behindASelection(between, () -> cancelPaper(manager, between.first(), body), output));

		assertNotNull(proofRow(proof).get("cancelled_at"));
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void correction_vsSelection_twoLeadsOneLandlord_noDeadlock(CapturedOutput output) throws Exception {
		CaseBetween between = caseBetween("Race Case Correction");
		Object proof = proofInForce(between.first());

		SurveyApiTestSupport.ok(behindASelection(between, correcting(between.first()), output));

		assertNotNull(proofRow(proof).get("corrected_at"));
		assertPaperState("CHECK_REQUIRED", between.first());
	}

	/** The completion reads the case again once it has it, finds it closed and goes on. */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void complete_vsSelection_twoLeadsOneLandlord_noDeadlock(CapturedOutput output) throws Exception {
		CaseBetween between = caseBetween("Race Case Completion");

		SurveyApiTestSupport.ok(behindASelection(between, completing(between.first()), output));

		assertEquals("COMPLETED", intakeRow(between.first()).get("status"));
	}
}
