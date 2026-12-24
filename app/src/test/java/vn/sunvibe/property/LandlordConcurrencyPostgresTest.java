package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

	private void awaitWaiters(int count) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
		while (System.nanoTime() < deadline) {
			if (count("select count(*) from pg_stat_activity where wait_event_type = 'Lock' and datname = current_database()") >= count) {
				return;
			}
			Thread.sleep(10);
		}
		throw new AssertionError(count + " commands never waited on a lock");
	}

	private record Answers(Result first, Result second) {
	}

	/** Both wait behind the held row in this order; then it lets go. */
	private Answers inOrder(Hold held, Callable<Result> first, Callable<Result> second) throws Exception {
		Future<Result> one;
		Future<Result> two;
		try (held) {
			one = executor.submit(first);
			awaitWaiters(1);
			two = executor.submit(second);
			awaitWaiters(2);
		}
		return new Answers(one.get(60, TimeUnit.SECONDS), two.get(60, TimeUnit.SECONDS));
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
		long version = survey.version(leadId);
		return () -> api.post(leader, LEADS + "/" + leadId + "/assign",
				Map.of("assigneeUserId", otherSale.userId(), "expectedVersion", version));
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

	/** An account confirmed this lead and may take that back at any time. */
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
		assertRefused(404, "NOT_FOUND", recordedFirst.second());
		assertNull(jdbc.queryForMap("select withdrawn_at from inventory_owner_proofs where id = ?", endedProof).get("withdrawn_at"));
		assertEquals("AWAITING_OWNER", blockOk(sale, recorded.leadId()).path("status").asString());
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
