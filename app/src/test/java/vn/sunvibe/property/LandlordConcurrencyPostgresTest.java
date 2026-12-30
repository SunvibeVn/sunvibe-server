package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.ChecklistApiTestSupport;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;
import vn.sunvibe.survey.core.domain.policy.common.SurveyTimeRules;

/**
 * Recording evidence on paper against each command it can meet (property-create paper-owner spec 6.1, 6.3). A third connection
 * holds the row both need; they queue behind it in a known order, so each race has one outcome. Needs Docker.
 */
class LandlordConcurrencyPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Đua";
	private static final String OTHER_NAME = "Trần Văn Kia";

	@Override
	String phonePrefix() {
		return "0841";
	}

	private Hold leadHeld(String leadId) throws Exception {
		return new Hold("select id from owner_leads where id = ? for no key update", leadId);
	}

	private Hold recordHeld(Object recordId) throws Exception {
		return new Hold("select id from landlord_parties where id = ? for no key update", recordId);
	}

	private record Answers(Result first, Result second) {
	}

	/** Both wait behind the held row in this order; then it lets go. */
	private Answers inOrder(Hold held, Callable<Result> first, Callable<Result> second) throws Exception {
		return inOrder(held, first, second, () -> null);
	}

	/** @param meanwhile runs to its end while both wait */
	private Answers inOrder(Hold held, Callable<Result> first, Callable<Result> second, Callable<?> meanwhile) throws Exception {
		return ports.withRecordWaitOfTheCommand(() -> {
			Future<Result> one;
			Future<Result> two;
			try (held) {
				one = executor.submit(first);
				awaitWaiters(1);
				two = executor.submit(second);
				awaitWaiters(2);
				meanwhile.call();
			}
			return new Answers(one.get(60, TimeUnit.SECONDS), two.get(60, TimeUnit.SECONDS));
		});
	}

	/** The command with the version of the block as it is now, so a request that waited carries the one from before. */
	private Callable<Result> recording(TestUser caller, String leadId, String fullName, String phone) throws Exception {
		Map<String, Object> body = evidence(fullName, phone, versionOf(caller, leadId));
		return () -> record(caller, leadId, body);
	}

	private Callable<Result> recording(String leadId, String fullName, String phone) throws Exception {
		return recording(sale, leadId, fullName, phone);
	}

	private Object recordOf(String leadId) {
		return evidenceInForce(leadId).get("party_id");
	}

	private int evidences(String leadId) {
		return count("select count(*) from inventory_owner_proofs where lead_id = ? and party_id is not null", leadId);
	}

	private void assertNothingButTheAttempt(String leadId, String phone, Map<String, Object> rowBefore) {
		assertEquals(1, attempts(leadId));
		assertEquals(0, evidences(leadId));
		assertEquals(List.of(), recordsWith(phone));
		assertEquals(rowBefore, intakeRow(leadId));
	}

	// ==================== one number, two leads ====================

	/** The first one waits for the history table, after it took the number; the second one does not wait for it. */
	@Test
	void record_twoSalesOneNewPhone() throws Exception {
		Passed first = selectedHouse("Race New Phone");
		Passed second = selectedHouse("Race New Phone");
		fixture.checklists().reassign(leader, second.leadId(), otherSale);
		String phone = recordPhone();
		Callable<Result> one = recording(first.leadId(), NAME, phone);
		Callable<Result> two = recording(otherSale, second.leadId(), NAME, phone);
		Future<Result> held;
		Result refused;

		try (Hold history = new Hold(() -> jdbc.execute("lock table landlord_party_history in share mode"))) {
			held = executor.submit(one);
			awaitWaiters(1);
			refused = two.call();
		}

		SurveyApiTestSupport.ok(held.get(60, TimeUnit.SECONDS));
		assertRefused(409, "CONCURRENT_MODIFICATION", refused);
		SurveyApiTestSupport.ok(two.call());
		assertEquals(1, recordsWith(phone).size());
		assertEquals(recordOf(first.leadId()), recordOf(second.leadId()));
	}

	/** A lead corrects its own record in place while another lead takes the number that record has so far. */
	@Test
	void record_correctsInPlace_vsBindFromAnotherLead() throws Exception {
		Passed corrected = selectedHouse("Race Correction");
		Passed binding = selectedHouse("Race Correction");
		String phone = recordPhone();
		String newPhone = recordPhone();
		recorded(corrected.leadId(), NAME, phone);
		Object record = recordOf(corrected.leadId());

		Answers boundFirst = inOrder(recordHeld(record), recording(binding.leadId(), OTHER_NAME, phone),
				recording(corrected.leadId(), NAME, newPhone));

		SurveyApiTestSupport.ok(boundFirst.first());
		SurveyApiTestSupport.ok(boundFirst.second());
		assertEquals(record, recordOf(binding.leadId()));
		assertEquals(NAME, party(record).get("full_name"));
		assertEquals(phone, party(record).get("phone"));
		assertEquals(recordsWith(newPhone).getFirst().get("id"), recordOf(corrected.leadId()));

		Passed correctedToo = selectedHouse("Race Correction Too");
		Passed bindingToo = selectedHouse("Race Correction Too");
		String phoneToo = recordPhone();
		String newPhoneToo = recordPhone();
		recorded(correctedToo.leadId(), NAME, phoneToo);
		Object recordToo = recordOf(correctedToo.leadId());

		Answers correctedFirst = inOrder(recordHeld(recordToo), recording(correctedToo.leadId(), NAME, newPhoneToo),
				recording(bindingToo.leadId(), OTHER_NAME, phoneToo));

		SurveyApiTestSupport.ok(correctedFirst.first());
		SurveyApiTestSupport.ok(correctedFirst.second());
		assertEquals(recordToo, recordOf(correctedToo.leadId()));
		assertEquals(newPhoneToo, party(recordToo).get("phone"));
		assertEquals(recordsWith(phoneToo).getFirst().get("id"), recordOf(bindingToo.leadId()));
		assertNotEquals(recordToo, recordOf(bindingToo.leadId()));
	}

	/** A lead lets go of its record, which nobody else uses, while another lead takes that record's number. */
	@Test
	void record_vsDiscardOfTheSameRecord() throws Exception {
		Passed leaving = selectedHouse("Race Discard");
		Passed binding = selectedHouse("Race Discard");
		String known = recordPhone();
		paperOwners().record(known);
		String phone = recordPhone();
		recorded(leaving.leadId(), NAME, phone);
		Object record = recordOf(leaving.leadId());

		Answers discardedFirst = inOrder(recordHeld(record), recording(leaving.leadId(), NAME, known),
				recording(binding.leadId(), OTHER_NAME, phone));

		SurveyApiTestSupport.ok(discardedFirst.first());
		SurveyApiTestSupport.ok(discardedFirst.second());
		assertNotNull(party(record).get("discarded_at"));
		assertNotEquals(record, recordOf(binding.leadId()));
		assertEquals(recordsWith(phone).getFirst().get("id"), recordOf(binding.leadId()));

		Passed leavingToo = selectedHouse("Race Discard Too");
		Passed bindingToo = selectedHouse("Race Discard Too");
		String phoneToo = recordPhone();
		recorded(leavingToo.leadId(), NAME, phoneToo);
		Object recordToo = recordOf(leavingToo.leadId());

		Answers boundFirst = inOrder(recordHeld(recordToo), recording(bindingToo.leadId(), OTHER_NAME, phoneToo),
				recording(leavingToo.leadId(), NAME, known));

		SurveyApiTestSupport.ok(boundFirst.first());
		SurveyApiTestSupport.ok(boundFirst.second());
		assertNull(party(recordToo).get("discarded_at"));
		assertEquals(recordToo, recordOf(bindingToo.leadId()));
		assertEquals(List.of("CREATED"), historyOf(recordToo));
	}

	/** Each lead types the number of the other's record, so both need both records: they lock them in id order. */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void record_twoLeadsSwapNumbers_noDeadlock(CapturedOutput output) throws Exception {
		Passed first = selectedHouse("Race Swap");
		Passed second = selectedHouse("Race Swap");
		String phoneOfFirst = recordPhone();
		String phoneOfSecond = recordPhone();
		recorded(first.leadId(), NAME, phoneOfFirst);
		recorded(second.leadId(), OTHER_NAME, phoneOfSecond);
		String lower = List.of(recordOf(first.leadId()).toString(), recordOf(second.leadId()).toString()).stream().sorted().toList()
				.getFirst();

		Answers answers = inOrder(recordHeld(lower), recording(first.leadId(), NAME, phoneOfSecond),
				recording(second.leadId(), OTHER_NAME, phoneOfFirst));

		SurveyApiTestSupport.ok(answers.first());
		SurveyApiTestSupport.ok(answers.second());
		for (String phone : List.of(phoneOfFirst, phoneOfSecond)) {
			assertEquals(1, recordsWith(phone).size());
		}
		assertEquals(recordsWith(phoneOfSecond).getFirst().get("id"), recordOf(first.leadId()));
		assertEquals(recordsWith(phoneOfFirst).getFirst().get("id"), recordOf(second.leadId()));
		assertFalse(output.getAll().contains("40P01"));
		assertFalse(output.getAll().contains("deadlock detected"));
	}

	@Test
	void record_recordLockHeld_409After3s() throws Exception {
		Passed passed = selectedHouse("Race Record Held");
		String phone = recordPhone();
		String record = paperOwners().record(phone);
		Map<String, Object> row = intakeRow(passed.leadId());
		Callable<Result> recording = recording(passed.leadId(), NAME, phone);
		long started = System.nanoTime();

		try (Hold hold = recordHeld(record)) {
			assertRefused(409, "CONCURRENT_MODIFICATION", recording.call());
		}

		assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(20), "it waits 3 seconds, not for the holder");
		assertEquals(1, attempts(passed.leadId()));
		assertEquals(0, evidences(passed.leadId()));
		assertEquals(row, intakeRow(passed.leadId()));
		SurveyApiTestSupport.ok(recording.call());
	}

	// ==================== one lead ====================

	private Callable<Result> reassignment(String leadId) {
		return reassignment(leadId, otherSale);
	}

	private Callable<Result> reassignment(String leadId, TestUser to) {
		long version = survey.version(leadId);
		return () -> api.post(leader, LEADS + "/" + leadId + "/assign",
				Map.of("assigneeUserId", to.userId(), "expectedVersion", version));
	}

	@Test
	void record_vsReassignment() throws Exception {
		Passed reassigned = selectedHouse("Race Reassignment");
		String phone = recordPhone();
		Map<String, Object> row = intakeRow(reassigned.leadId());
		Answers reassignedFirst = inOrder(leadHeld(reassigned.leadId()), reassignment(reassigned.leadId()),
				recording(reassigned.leadId(), NAME, phone));
		SurveyApiTestSupport.ok(reassignedFirst.first());
		assertRefused(404, "NOT_FOUND", reassignedFirst.second());
		assertNothingButTheAttempt(reassigned.leadId(), phone, row);

		Passed recorded = selectedHouse("Race Reassignment Too");
		Answers recordedFirst = inOrder(leadHeld(recorded.leadId()), recording(recorded.leadId(), NAME, recordPhone()),
				reassignment(recorded.leadId()));
		SurveyApiTestSupport.ok(recordedFirst.first());
		SurveyApiTestSupport.ok(recordedFirst.second());
		assertEquals("AWAITING_OWNER", blockOk(otherSale, recorded.leadId()).path("status").asString());
		assertEquals(sale.userId(), evidenceInForce(recorded.leadId()).get("recorded_by_user_id"));
	}

	private Callable<Result> closure(String leadId) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("toStatus", "WITHDRAWN");
		body.put("expectedVersion", survey.version(leadId));
		body.put("reason", "Told by the owner");
		return () -> api.post(leader, LEADS + "/" + leadId + "/status-changes", body);
	}

	@Test
	void record_vsClosureOfTheLead() throws Exception {
		Passed closed = selectedHouse("Race Closure");
		String phone = recordPhone();
		Map<String, Object> row = intakeRow(closed.leadId());
		Answers closedFirst = inOrder(leadHeld(closed.leadId()), closure(closed.leadId()), recording(closed.leadId(), NAME, phone));
		SurveyApiTestSupport.ok(closedFirst.first());
		assertRefused(409, "INTAKE_STATE", closedFirst.second());
		assertNothingButTheAttempt(closed.leadId(), phone, row);

		Passed recorded = selectedHouse("Race Closure Too");
		Answers recordedFirst = inOrder(leadHeld(recorded.leadId()), recording(recorded.leadId(), NAME, recordPhone()),
				closure(recorded.leadId()));
		SurveyApiTestSupport.ok(recordedFirst.first());
		SurveyApiTestSupport.ok(recordedFirst.second());
		assertEquals(1, evidences(recorded.leadId()));
		assertTrue(blockOk(sale, recorded.leadId()).path("status").isNull());
	}

	private Result newCycle(String leadId) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("expectedVersion", survey.version(leadId));
		body.put("newIntent", "SHORT_TERM_RENT");
		body.put("askingPrice", null);
		body.put("reason", "Owner changed plans");
		body.put("basis", ChecklistApiTestSupport.basis(LocalDate.now(SurveyTimeRules.ZONE), "Owner called"));
		return api.post(leader, LEADS + "/" + leadId + "/intent-changes", body);
	}

	/** A lead with a passed survey changes its requirement only after that survey was reopened, which is where the race is. */
	@Test
	void record_vsNewCycleOfTheLead() throws Exception {
		Passed passed = selectedHouse("Race New Cycle");
		String phone = recordPhone();
		Map<String, Object> row = intakeRow(passed.leadId());

		Callable<Result> recording = recording(passed.leadId(), NAME, phone);
		Future<Result> refused;
		Future<Void> reopened;

		try (Hold hold = leadHeld(passed.leadId())) {
			reopened = executor.submit(() -> {
				fixture.requalify(leader, passed.checklistId(), "OTHER");
				return null;
			});
			awaitWaiters(1);
			refused = executor.submit(recording);
			awaitWaiters(2);
		}
		reopened.get(60, TimeUnit.SECONDS);

		assertRefused(409, "INTAKE_STATE", refused.get(60, TimeUnit.SECONDS));
		assertNothingButTheAttempt(passed.leadId(), phone, row);
		SurveyApiTestSupport.ok(newCycle(passed.leadId()));
		assertRefused(409, "INTAKE_STATE", recording.call());
		assertEquals(0, evidences(passed.leadId()));
		assertEquals(row, intakeRow(passed.leadId()));
	}

	private int proofsInForce(String leadId) {
		return count("select count(*) from inventory_owner_proofs where lead_id = ? and withdrawn_at is null and voided_at is null", leadId);
	}

	@Test
	void record_vsAccountConfirmation_oneProofInForce() throws Exception {
		Passed confirmed = selectedHouse("Race Confirmation");
		TestUser owner = owner();
		Issued issued = onAccountPath(() -> issued(confirmed.leadId(), address(owner)));
		Answers confirmedFirst = inOrder(leadHeld(confirmed.leadId()),
				() -> confirm(owner, issued.requestId(), issued.code(), passwordOf(owner), STATEMENT),
				recording(confirmed.leadId(), NAME, recordPhone()));
		assertEquals(204, confirmedFirst.first().status(), confirmedFirst.first().rawBody());
		assertRefused(409, "CONCURRENT_MODIFICATION", confirmedFirst.second());
		String account = proofIdOf(confirmed.leadId());
		recorded(confirmed.leadId(), NAME, recordPhone());
		assertNotNull(jdbc.queryForMap("select voided_at from inventory_owner_proofs where id = ?", account).get("voided_at"));
		assertEquals(1, proofsInForce(confirmed.leadId()));

		Passed recorded = selectedHouse("Race Confirmation Too");
		Issued ended = onAccountPath(() -> issued(recorded.leadId(), address(owner)));
		Answers recordedFirst = inOrder(leadHeld(recorded.leadId()), recording(recorded.leadId(), NAME, recordPhone()),
				() -> confirm(owner, ended.requestId(), ended.code(), passwordOf(owner), STATEMENT));
		SurveyApiTestSupport.ok(recordedFirst.first());
		assertRefused(400, "CONFIRMATION_INVALID", recordedFirst.second());
		assertEquals(1, proofsInForce(recorded.leadId()));
		assertEquals("REQUIRED", evidenceInForce(recorded.leadId()).get("owner_check"));
	}

	/** A lead that an account has confirmed. */
	private Issued confirmedOnAccount(Passed passed, TestUser owner) throws Exception {
		return onAccountPath(() -> {
			Issued issued = issued(passed.leadId(), address(owner));
			confirmed(owner, issued);
			return issued;
		});
	}

	@Test
	void record_vsAccountWithdrawal() throws Exception {
		TestUser owner = owner();
		Passed withdrawn = selectedHouse("Race Withdrawal");
		Issued issued = confirmedOnAccount(withdrawn, owner);
		String account = proofIdOf(withdrawn.leadId());
		Answers withdrawnFirst = inOrder(leadHeld(withdrawn.leadId()), () -> withdraw(owner, issued.requestId(), passwordOf(owner)),
				recording(withdrawn.leadId(), NAME, recordPhone()));
		assertEquals(204, withdrawnFirst.first().status(), withdrawnFirst.first().rawBody());
		assertRefused(409, "CONCURRENT_MODIFICATION", withdrawnFirst.second());
		Map<String, Object> before = jdbc.queryForMap("select * from inventory_owner_proofs where id = ?", account);
		assertNotNull(before.get("withdrawn_at"));
		recorded(withdrawn.leadId(), NAME, recordPhone());
		assertEquals(before, jdbc.queryForMap("select * from inventory_owner_proofs where id = ?", account));

		Passed recorded = selectedHouse("Race Withdrawal Too");
		Issued ended = confirmedOnAccount(recorded, owner);
		String endedProof = proofIdOf(recorded.leadId());
		Answers recordedFirst = inOrder(leadHeld(recorded.leadId()), recording(recorded.leadId(), NAME, recordPhone()),
				() -> withdraw(owner, ended.requestId(), passwordOf(owner)));
		SurveyApiTestSupport.ok(recordedFirst.first());
		assertEquals(204, recordedFirst.second().status(), recordedFirst.second().rawBody());
		assertNotNull(jdbc.queryForMap("select withdrawn_at from inventory_owner_proofs where id = ?", endedProof).get("withdrawn_at"));
		assertEquals("AWAITING_OWNER", blockOk(sale, recorded.leadId()).path("status").asString());
		assertEquals("CHECK_REQUIRED", blockOk(sale, recorded.leadId()).path("paperOwner").path("state").asString());
	}

	/** A lead whose account confirmed before it went to paper, with that account's withdrawal as a request. */
	private record Leaving(String leadId, String accountProof, Callable<Result> withdrawal) {
	}

	private Leaving leaving(String text, String phone) throws Exception {
		TestUser owner = owner();
		Passed passed = selectedHouse(text);
		Issued issued = confirmedOnAccount(passed, owner);
		String account = proofIdOf(passed.leadId());
		recorded(passed.leadId(), NAME, phone);
		return new Leaving(passed.leadId(), account, () -> withdraw(owner, issued.requestId(), passwordOf(owner)));
	}

	private void assertLeft(Leaving lead, Result answer) {
		assertEquals(204, answer.status(), answer.rawBody());
		assertNotNull(proofRow(lead.accountProof()).get("withdrawn_at"));
	}

	/** Behind the account's word the accepted evidence is recorded again; before it the evidence still stands. */
	@Test
	void accountsTry_vsRecord() throws Exception {
		String phone = recordPhone();
		Leaving left = leaving("Race Word Record", phone);
		accepted(manager, left.leadId());
		Answers leftFirst = inOrder(leadHeld(left.leadId()), left.withdrawal(), recording(left.leadId(), NAME, phone));
		assertLeft(left, leftFirst.first());
		SurveyApiTestSupport.ok(leftFirst.second());

		String phoneToo = recordPhone();
		Leaving later = leaving("Race Word Record Too", phoneToo);
		accepted(manager, later.leadId());
		String standing = proofInForce(later.leadId());
		Answers recordFirst = inOrder(leadHeld(later.leadId()), recording(later.leadId(), NAME, phoneToo), later.withdrawal());
		assertRefused(409, "LANDLORD_ALREADY_CHECKED", recordFirst.first());
		assertLeft(later, recordFirst.second());
		assertEquals(standing, proofInForce(later.leadId()));
	}

	/** The meeting was before the account's word: it accepts nothing behind it, and what it accepted before it completes nothing. */
	@Test
	void accountsTry_vsAccept() throws Exception {
		Leaving left = leaving("Race Word Accept", recordPhone());
		Answers leftFirst = inOrder(leadHeld(left.leadId()), left.withdrawal(), accepting(manager, left.leadId()));
		assertLeft(left, leftFirst.first());
		assertRefused(400, "PAPER_CHECK_INCOMPLETE", leftFirst.second());
		assertEquals("AWAITING_OWNER", intakeRow(left.leadId()).get("status"));

		Leaving later = leaving("Race Word Accept Too", recordPhone());
		Answers acceptFirst = inOrder(leadHeld(later.leadId()), accepting(manager, later.leadId()), later.withdrawal());
		SurveyApiTestSupport.ok(acceptFirst.first());
		assertLeft(later, acceptFirst.second());
		assertTrue(blockOk(sale, later.leadId()).path("takesEvidence").asBoolean());
	}

	// ==================== a check ====================

	private String waiting(String text, String phone) throws Exception {
		String lead = selectedHouse(text).leadId();
		recorded(lead, NAME, phone);
		return lead;
	}

	/** What this checker read before the race, as an acceptance. */
	private Callable<Result> accepting(TestUser checker, String leadId) throws Exception {
		Map<String, Object> body = meeting(checkContextOk(checker, leadId));
		return () -> accept(checker, leadId, body);
	}

	private Callable<Result> refusing(TestUser checker, String leadId) throws Exception {
		Map<String, Object> body = refusal(checkContextOk(checker, leadId), "OTHER");
		return () -> refusePaper(checker, leadId, body);
	}

	private Callable<Result> cancelling(TestUser checker, String leadId) throws Exception {
		Map<String, Object> body = cancellation(checkContextOk(checker, leadId));
		return () -> cancelPaper(checker, leadId, body);
	}

	private int checksStored(String leadId, String type) {
		return count("select count(*) from landlord_party_history where lead_id = ? and type = ?", leadId, type);
	}

	@Test
	void accept_vsRecordAgain() throws Exception {
		String phone = recordPhone();
		String recorded = waiting("Race Accept Record", phone);
		Answers recordedFirst = inOrder(leadHeld(recorded), recording(recorded, NAME, phone), accepting(manager, recorded));
		SurveyApiTestSupport.ok(recordedFirst.first());
		assertRefused(409, "CONCURRENT_MODIFICATION", recordedFirst.second());
		assertEquals("REQUIRED", evidenceInForce(recorded).get("owner_check"));

		String accepted = waiting("Race Accept Record Too", recordPhone());
		String proof = proofInForce(accepted);
		Answers acceptedFirst = inOrder(leadHeld(accepted), accepting(manager, accepted), recording(accepted, NAME, recordPhone()));
		SurveyApiTestSupport.ok(acceptedFirst.first());
		assertRefused(409, "LANDLORD_ALREADY_CHECKED", acceptedFirst.second());
		assertEquals(proof, proofInForce(accepted));
	}

	@Test
	void accept_twice_secondRefused() throws Exception {
		String lead = waiting("Race Accept Twice", recordPhone());

		Answers answers = inOrder(leadHeld(lead), accepting(manager, lead), accepting(admin, lead));

		SurveyApiTestSupport.ok(answers.first());
		assertRefused(409, "INTAKE_STATE", answers.second());
		assertEquals(1, checksStored(lead, "ACCEPTED"));
		assertEquals(manager.userId(), evidenceInForce(lead).get("owner_check_by_user_id"));
	}

	@Test
	void accept_vsRefuse_secondRefused() throws Exception {
		String accepted = waiting("Race Accept Refuse", recordPhone());
		Answers acceptedFirst = inOrder(leadHeld(accepted), accepting(manager, accepted), refusing(admin, accepted));
		SurveyApiTestSupport.ok(acceptedFirst.first());
		assertRefused(409, "INTAKE_STATE", acceptedFirst.second());
		assertEquals("DONE", evidenceInForce(accepted).get("owner_check"));

		String refused = waiting("Race Accept Refuse Too", recordPhone());
		Object record = recordOf(refused);
		Answers refusedFirst = inOrder(leadHeld(refused), refusing(admin, refused), accepting(manager, refused));
		SurveyApiTestSupport.ok(refusedFirst.first());
		assertRefused(409, "INTAKE_STATE", refusedFirst.second());
		assertEquals(0, checksStored(refused, "ACCEPTED"));
		assertNull(party(record).get("checked_at"));
	}

	/** Both speak of the same evidence, read before either of them ran. */
	@Test
	void accept_vsCancel_bothOrders() throws Exception {
		String accepted = waiting("Race Accept Cancel", recordPhone());
		Answers acceptedFirst = inOrder(leadHeld(accepted), accepting(manager, accepted), cancelling(admin, accepted));
		SurveyApiTestSupport.ok(acceptedFirst.first());
		assertRefused(409, "CONCURRENT_MODIFICATION", acceptedFirst.second());
		assertEquals("DONE", evidenceInForce(accepted).get("owner_check"));
		SurveyApiTestSupport.ok(cancelling(admin, accepted).call());

		String cancelled = waiting("Race Accept Cancel Too", recordPhone());
		Answers cancelledFirst = inOrder(leadHeld(cancelled), cancelling(admin, cancelled), accepting(manager, cancelled));
		assertRefused(409, "INTAKE_STATE", cancelledFirst.first());
		SurveyApiTestSupport.ok(cancelledFirst.second());
		assertEquals(0, checksStored(cancelled, "ACCEPTANCE_CANCELLED"));
	}

	/** A checker who becomes the assignee while their acceptance waits has a part in the lead by then. */
	@Test
	void accept_vsReassignment_newAssigneeIsNoChecker() throws Exception {
		TestUser both = staff("Race Checker", "SALE_LEADER", "SALES_MANAGER");
		String lead = waiting("Race Accept Reassignment", recordPhone());

		Answers assignedFirst = inOrder(leadHeld(lead), reassignment(lead, both), accepting(both, lead));

		SurveyApiTestSupport.ok(assignedFirst.first());
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", assignedFirst.second());
		assertEquals("REQUIRED", evidenceInForce(lead).get("owner_check"));
		assertEquals(1, accessRows(lead, DENIED));

		String accepted = waiting("Race Accept Reassignment Too", recordPhone());
		Answers acceptedFirst = inOrder(leadHeld(accepted), accepting(both, accepted), reassignment(accepted, both));
		SurveyApiTestSupport.ok(acceptedFirst.first());
		SurveyApiTestSupport.ok(acceptedFirst.second());
		assertEquals("OWNER_CONFIRMED", blockOk(both, accepted).path("status").asString());
	}

	@Test
	void accept_vsClosure_bothOrders() throws Exception {
		String closed = waiting("Race Accept Closure", recordPhone());
		List<Object> before = storedOf(closed);
		Answers closedFirst = inOrder(leadHeld(closed), closure(closed), accepting(manager, closed));
		SurveyApiTestSupport.ok(closedFirst.first());
		assertRefused(409, "INTAKE_STATE", closedFirst.second());
		assertEquals(before, storedOf(closed));

		String accepted = waiting("Race Accept Closure Too", recordPhone());
		Answers acceptedFirst = inOrder(leadHeld(accepted), accepting(manager, accepted), closure(accepted));
		SurveyApiTestSupport.ok(acceptedFirst.first());
		SurveyApiTestSupport.ok(acceptedFirst.second());
		assertEquals("DONE", evidenceInForce(accepted).get("owner_check"));
		assertTrue(blockOk(manager, accepted).path("status").isNull());
	}

	/** One landlord, two leads, and nobody checked them yet: the first acceptance changes the record the other checker read. */
	@Test
	void accept_twoLeadsNewRecord_secondReadsAgain() throws Exception {
		String phone = recordPhone();
		String first = waiting("Race Two New", phone);
		String second = waiting("Race Two New", phone);
		Object record = recordOf(first);

		Answers answers = inOrder(recordHeld(record), accepting(manager, first), accepting(admin, second));

		SurveyApiTestSupport.ok(answers.first());
		assertRefused(409, "CONCURRENT_MODIFICATION", answers.second());
		assertEquals("REQUIRED", evidenceInForce(second).get("owner_check"));
		SurveyApiTestSupport.ok(accepting(admin, second).call());
		assertEquals(evidenceInForce(first).get("owner_check_at"), party(record).get("checked_at"));
	}

	@Test
	void accept_twoLeadsUsedRecord_bothOk() throws Exception {
		String phone = recordPhone();
		String record = paperOwners().record(phone);
		String first = waiting("Race Two Used", phone);
		String second = waiting("Race Two Used", phone);
		Map<String, Object> before = party(record);

		Answers answers = inOrder(recordHeld(record), accepting(manager, first), accepting(admin, second));

		SurveyApiTestSupport.ok(answers.first());
		SurveyApiTestSupport.ok(answers.second());
		assertEquals(before, party(record));
	}

	/** The checker worked the other lead; a manager decides that both are one home while the cancellation waits (spec 5.2). */
	@Test
	void cancel_vsCaseDecision_sideRuleReadAgain() throws Exception {
		TestUser worker = staff("Race Side Worker", "SALES_MANAGER");
		String lead = waiting("Race Case", recordPhone());
		accepted(manager, lead);
		String rival = waiting("Race Case Rival", recordPhone());
		accepted(manager, rival);
		workedOn(rival, worker);
		String id = ids.generateId();
		jdbc.update("insert into inventory_duplicate_cases (id, intake_id, candidate_intake_id, pair_key, scope_hash,"
						+ " candidate_scope_hash, signal, status, created_at) values (?, ?, ?, ?, ?, ?, 'INTAKE', 'OPEN', now())", id,
				intakeId(lead), intakeId(rival), "I:" + id, evidenceInForce(lead).get("scope_hash"),
				evidenceInForce(rival).get("scope_hash"));
		Map<String, Object> decision = Map.of("outcome", "SAME_ASSET", "proceedingIntakeId", intakeId(rival), "basis",
				"Checked both files", "ownerAnswer", "OTHER_PERSON", "expectedVersion", 0);

		Answers decidedFirst = inOrder(leadHeld(lead), () -> api.post(manager, CASES + "/" + id + "/decision", decision),
				cancelling(worker, lead));

		SurveyApiTestSupport.ok(decidedFirst.first());
		assertRefused(403, "CASE_NOT_ALLOWED", decidedFirst.second());
		assertNull(evidenceInForce(lead).get("cancelled_at"));
		SurveyApiTestSupport.ok(cancelling(manager, lead).call());
	}

	/** Two leads with accepted evidence each, of which the second one goes on, and who worked that second one (PL-47). */
	private record HeldLeads(String waiting, String winner, TestUser ofTheWinner) {
	}

	private HeldLeads heldLeads(String text) throws Exception {
		String lead = waiting(text, recordPhone());
		accepted(manager, lead);
		String winner = waiting(text + " Winner", recordPhone());
		accepted(manager, winner);
		TestUser worker = staff(text + " Worker", "SALES_MANAGER");
		workedOn(winner, worker);
		return new HeldLeads(lead, winner, worker);
	}

	/** What an independent checker read, as a meeting with the landlord right now. */
	private Map<String, Object> meetingRightNow(String leadId) throws Exception {
		return with(meeting(checkContextOk(manager, leadId)), "contactedAt", Instant.now().toString());
	}

	private String caseStateOf(String leadId) throws Exception {
		return blockOk(sale, leadId).path("caseState").asString();
	}

	/** The two commands hold different leads, so nothing orders them: who may check does not hang on the first one (spec 6.3). */
	@Test
	void heldSide_firstGoes_vsAccept_bothOrders() throws Exception {
		HeldLeads gone = heldLeads("Race First Goes");
		paperOwners().pairDecided(intakeId(gone.waiting()), intakeId(gone.winner()));
		corrected(admin, gone.waiting());
		Map<String, Object> met = meetingRightNow(gone.waiting());

		Answers afterwards = inOrder(leadHeld(gone.waiting()), () -> accept(gone.ofTheWinner(), gone.waiting(), met),
				() -> accept(manager, gone.waiting(), met), () -> homeWithdrawn(sale, gone.winner()));

		assertRefused(403, "CASE_NOT_ALLOWED", afterwards.first());
		SurveyApiTestSupport.ok(afterwards.second());
		assertEquals("DECIDED", caseStateOf(gone.waiting()));

		HeldLeads there = heldLeads("Race Accept First");
		paperOwners().pairDecided(intakeId(there.waiting()), intakeId(there.winner()));
		corrected(admin, there.waiting());
		Map<String, Object> metBefore = meetingRightNow(there.waiting());
		Map<String, Object> withdrawal = withdrawal(versionOf(sale, there.winner()));
		Future<Result> withdrawing;
		try (Hold first = leadHeld(there.winner())) {
			withdrawing = executor.submit(() -> withdrawLandlord(sale, there.winner(), withdrawal));
			awaitWaiters(1);
			assertRefused(403, "CASE_NOT_ALLOWED", accept(there.ofTheWinner(), there.waiting(), metBefore));
			SurveyApiTestSupport.ok(accept(manager, there.waiting(), metBefore));
			assertEquals("WAITING", caseStateOf(there.waiting()));
		}
		SurveyApiTestSupport.ok(withdrawing.get(60, TimeUnit.SECONDS));
		assertEquals("DECIDED", caseStateOf(there.waiting()));
	}

	/** The lead orders them: evidence accepted first is from before the ruling, and one that comes later is asked by the ruling. */
	@Test
	void heldSide_decision_vsAccept_bothOrders() throws Exception {
		for (boolean acceptedFirst : List.of(true, false)) {
			HeldLeads leads = heldLeads("Race Ruling " + acceptedFirst);
			// Before the case: a correction closes what is not ruled yet
			corrected(admin, leads.waiting());
			String id = paperOwners().pairOpen(intakeId(leads.waiting()), intakeId(leads.winner()));
			Map<String, Object> met = meetingRightNow(leads.waiting());
			// Only a landlord whom a manager has accepted is one that the ruling asks about
			Map<String, Object> ruling = new LinkedHashMap<>(Map.of("outcome", "SAME_ASSET", "proceedingIntakeId",
					intakeId(leads.winner()), "basis", "Checked both files", "expectedVersion", 0));
			ruling.put("ownerAnswer", acceptedFirst ? "OTHER_PERSON" : null);
			Callable<Result> accepting = () -> accept(leads.ofTheWinner(), leads.waiting(), met);
			Callable<Result> deciding = () -> api.post(manager, CASES + "/" + id + "/decision", ruling);

			Answers answers = acceptedFirst ? inOrder(leadHeld(leads.waiting()), accepting, deciding)
					: inOrder(leadHeld(leads.waiting()), deciding, accepting);

			SurveyApiTestSupport.ok(answers.first());
			if (acceptedFirst) {
				SurveyApiTestSupport.ok(answers.second());
			} else {
				assertRefused(403, "CASE_NOT_ALLOWED", answers.second());
				assertEquals("REQUIRED", evidenceInForce(leads.waiting()).get("owner_check"));
				SurveyApiTestSupport.ok(accept(manager, leads.waiting(), met));
			}
			assertEquals("WAITING", caseStateOf(leads.waiting()));
			homeWithdrawn(sale, leads.winner());
			assertEquals(acceptedFirst ? "WAITING" : "DECIDED", caseStateOf(leads.waiting()));
		}
	}

	/** A part in the other side can begin while the command waits for its own record, so it is asked again (spec 6.2). */
	@Test
	void heldSide_typerOfOtherSide_askedAgain() throws Exception {
		for (String command : List.of("accept", "refuse", "cancel")) {
			HeldLeads leads = heldLeads("Race Held " + command);
			TestUser typer = staff("Race Held Typer " + command, "SALES_MANAGER");
			String record = partyOf(leads.winner());
			jdbc.update("update landlord_parties set phone_by_user_id = ? where id = ?", typer.userId(), record);
			paperOwners().pairDecided(intakeId(leads.waiting()), intakeId(leads.winner()));
			if (!command.equals("cancel")) {
				corrected(admin, leads.waiting());
			}
			JsonNode context = checkContextOk(typer, leads.waiting());
			Callable<Result> check = switch (command) {
				case "accept" -> () -> accept(typer, leads.waiting(), with(meeting(context), "contactedAt", Instant.now().toString()));
				case "refuse" -> () -> refusePaper(typer, leads.waiting(), refusal(context, "OTHER"));
				default -> () -> cancelPaper(typer, leads.waiting(), cancellation(context));
			};
			Map<String, Object> evidence = evidenceInForce(leads.waiting());
			Future<Result> late;
			try (Hold own = recordHeld(partyOf(leads.waiting()))) {
				late = executor.submit(check);
				awaitWaiters(1);
				jdbc.update("update landlord_parties set checked_at = null where id = ?", record);
			}

			assertRefused(403, "CASE_NOT_ALLOWED", late.get(60, TimeUnit.SECONDS));
			assertEquals(evidence, evidenceInForce(leads.waiting()), command);
		}
	}

	/**
	 * Whoever typed the contact may check while others have verified it. That ends on another lead while their command waits for
	 * the record, so it is asked again once the record is held (spec 5.2, 6.2).
	 */
	@Test
	void check_typerMayNoLonger_askedAgain() throws Exception {
		for (String command : List.of("accept", "refuse", "cancel")) {
			String phone = recordPhone();
			String record = paperOwners().record(phone);
			TestUser typer = staff("Race Typer " + command, "SALES_MANAGER");
			jdbc.update("update landlord_parties set phone_by_user_id = ? where id = ?", typer.userId(), record);
			String lead = waiting("Race Typer " + command, phone);
			if (command.equals("cancel")) {
				accepted(manager, lead);
			}
			JsonNode context = checkContextOk(typer, lead);
			long next = context.path("landlordVersion").asLong() + 1;
			Callable<Result> check = switch (command) {
				case "accept" -> () -> accept(typer, lead, with(meeting(context), "landlordVersion", next));
				case "refuse" -> () -> refusePaper(typer, lead, refusal(context, "OTHER"));
				default -> () -> cancelPaper(typer, lead, with(cancellation(context), "landlordVersion", next));
			};
			Map<String, Object> evidence = evidenceInForce(lead);
			Future<Result> late;
			try (Hold otherLead = new Hold(() -> jdbc.update("update landlord_parties set checked_at = null, version = version + 1"
					+ " where id = ?", record))) {
				late = executor.submit(check);
				awaitWaiters(1);
			}
			assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", late.get(60, TimeUnit.SECONDS));
			assertEquals(evidence, evidenceInForce(lead), command);
			assertNull(party(record).get("checked_at"), command);
			assertEquals(1, accessRows(lead, DENIED), command);
		}
	}

	/** What a withdrawal of the landlord leaves on evidence of another lead is written while a check of it waits (spec 6.1). */
	private Hold withdrawing(String proofId) throws Exception {
		return new Hold(() -> {
			jdbc.queryForList("select id from landlord_parties where id = (select party_id from inventory_owner_proofs where id = ?)"
					+ " for no key update", proofId);
			jdbc.update("update inventory_owner_proofs set withdrawn_at = now() where id = ?", proofId);
		});
	}

	@Test
	void check_evidenceStampedMeanwhile_readAgain() throws Exception {
		for (boolean accepts : List.of(true, false)) {
			String lead = waiting("Race Stamped", recordPhone());
			String proof = proofInForce(lead);
			Callable<Result> check = accepts ? accepting(manager, lead) : refusing(manager, lead);
			Future<Result> late;
			try (Hold stop = withdrawing(proof)) {
				late = executor.submit(check);
				awaitWaiters(1);
			}
			assertRefused(409, "INTAKE_STATE", late.get(60, TimeUnit.SECONDS));
			Map<String, Object> stored = jdbc.queryForMap("select * from inventory_owner_proofs where id = ?", proof);
			assertNotNull(stored.get("withdrawn_at"));
			assertEquals("REQUIRED", stored.get("owner_check"));
		}

		String lead = waiting("Race Stamped Accepted", recordPhone());
		String proof = proofInForce(lead);
		accepted(manager, lead);
		Callable<Result> cancelling = cancelling(admin, lead);
		Future<Result> late;
		try (Hold stop = withdrawing(proof)) {
			late = executor.submit(cancelling);
			awaitWaiters(1);
		}
		SurveyApiTestSupport.ok(late.get(60, TimeUnit.SECONDS));
		Map<String, Object> stored = jdbc.queryForMap("select * from inventory_owner_proofs where id = ?", proof);
		assertNotNull(stored.get("cancelled_at"));
		assertNotNull(stored.get("withdrawn_at"), "the cancellation keeps what was written before it");
	}

	/** The new evidence names the record of the one it replaces, so nothing lets go of it. */
	@Test
	void recordThenRecordAgainThenAccept_recordStays() throws Exception {
		String phone = recordPhone();
		String lead = waiting("Race Record Stays", phone);
		Object record = recordOf(lead);
		SurveyApiTestSupport.ok(recording(lead, NAME, phone).call());
		accepted(manager, lead);
		assertEquals(record, recordOf(lead));
		assertNull(party(record).get("discarded_at"));
		assertEquals(List.of("CREATED", "ACCEPTED"), historyOf(record));

		// Another lead lets go of a record while its evidence here is accepted, in both orders
		String known = recordPhone();
		paperOwners().record(known);
		for (boolean leavesFirst : List.of(true, false)) {
			String shared = recordPhone();
			String leaving = waiting("Race Record Leaving", shared);
			String staying = waiting("Race Record Staying", shared);
			Object both = recordOf(staying);
			Callable<Result> leave = recording(leaving, NAME, known);
			Callable<Result> accept = accepting(manager, staying);
			Answers answers = inOrder(recordHeld(both), leavesFirst ? leave : accept, leavesFirst ? accept : leave);
			SurveyApiTestSupport.ok(answers.first());
			SurveyApiTestSupport.ok(answers.second());
			assertNull(party(both).get("discarded_at"));
			assertNotNull(party(both).get("checked_at"));
		}
	}

	/** Requests sent at once are counted one after the other, so no two of them take the last place. */
	@Test
	void record_limits_parallel() throws Exception {
		Passed passed = selectedHouse("Race Limit");
		Map<String, Object> stale = evidence(NAME, recordPhone(), 99L);
		CountDownLatch ready = new CountDownLatch(12);
		CountDownLatch gate = new CountDownLatch(1);
		List<Future<Result>> answers = new ArrayList<>();
		for (int i = 0; i < 12; i++) {
			answers.add(executor.submit(() -> {
				ready.countDown();
				gate.await();
				return record(sale, passed.leadId(), stale);
			}));
		}
		assertTrue(ready.await(30, TimeUnit.SECONDS));
		gate.countDown();

		int refused = 0;
		for (Future<Result> answer : answers) {
			Result result = answer.get(60, TimeUnit.SECONDS);
			if (result.status() == 429) {
				refused++;
			} else {
				assertRefused(409, "CONCURRENT_MODIFICATION", result);
			}
		}
		assertEquals(2, refused);
		assertEquals(10, attempts(passed.leadId()));
	}
}
