package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * A completion and a restoration on evidence on paper against each command they can meet (property-create paper-owner spec
 * 6.1, 6.3). Another connection holds the row both need, so each race has one outcome. What a stop, a recheck or a withdrawal
 * of the landlord leaves is written by {@link PaperOwnerFixture} under the lock of the record. Needs Docker.
 */
class PaperCompletionConcurrencyPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Song Song";
	private static final String CLOSED = "OWNER_PROOF_REQUIRED";

	@Override
	String phonePrefix() {
		return "0820";
	}

	/** An intake with accepted evidence of this record and all that a completion needs, and that completion as its Sale sends it. */
	private record Ready(String leadId, String recordId, Callable<Result> completion) {
	}

	private Ready ready(String text, String phone) throws Exception {
		Passed passed = house(unique(text));
		acceptedEvidence(passed, NAME, phone);
		readyToComplete(passed);
		return readyOn(passed.leadId());
	}

	private Ready ready(String text) throws Exception {
		return ready(text, recordPhone());
	}

	private Ready readyOn(String leadId) throws Exception {
		Long version = versionOf(sale, leadId);
		String hash = previewOk(leadId).path("previewHash").asString();
		return new Ready(leadId, partyOf(leadId), () -> complete(sale, leadId, version, hash));
	}

	private record Answers(Result first, Result second) {
	}

	/** Both wait behind the lead's row in this order; then it is let go. */
	private Answers inOrder(String leadId, Callable<Result> first, Callable<Result> second) throws Exception {
		Future<Result> one;
		Future<Result> two;
		try (Hold lead = new Hold("select id from owner_leads where id = ? for no key update", leadId)) {
			one = executor.submit(first);
			awaitWaiters(1);
			two = executor.submit(second);
			awaitWaiters(2);
		}
		return new Answers(one.get(60, TimeUnit.SECONDS), two.get(60, TimeUnit.SECONDS));
	}

	private void lockRecord(String recordId) {
		jdbc.queryForList("select id from landlord_parties where id = ? for no key update", recordId);
	}

	/** The command is sent while another connection holds the record and has made this change; the change is there once it goes on. */
	private Result during(String recordId, Runnable change, Callable<Result> command) throws Exception {
		Future<Result> late;
		try (Hold record = new Hold(() -> {
			lockRecord(recordId);
			change.run();
		})) {
			late = executor.submit(command);
			awaitWaiters(1);
		}
		return late.get(60, TimeUnit.SECONDS);
	}

	/** All that a completion or a restoration of this lead writes. */
	private List<Object> writtenBy(String leadId) {
		String intake = intakeId(leadId);
		return List.of(intakeRow(leadId),
				jdbc.queryForList("select id, owner_check, voided_at from inventory_owner_proofs where lead_id = ? order by id", leadId),
				count("select count(*) from inventory_intake_events where intake_id = ?", intake),
				count("select count(*) from owner_lead_activities where lead_id = ? and type like 'INVENTORY_INTAKE_%'", leadId),
				jdbc.queryForList("select o.* from property_ownerships o join inventory_intakes i on i.result_property_id = o.property_id"
						+ " where i.id = ? order by o.id", intake),
				count("select count(*) from properties"), count("select count(*) from units"));
	}

	private void assertClosedDuring(Ready ready, Runnable change) throws Exception {
		List<Object> before = writtenBy(ready.leadId());

		Result answer = during(ready.recordId(), change, ready.completion());

		assertRefused(409, CLOSED, answer);
		assertEquals(before, writtenBy(ready.leadId()));
	}

	private void assertCompleted(String leadId, Result answer) {
		assertEquals(200, answer.status(), answer.rawBody());
		assertEquals("COMPLETED", intakeRow(leadId).get("status"));
		assertEquals(proofInForce(leadId), intakeRow(leadId).get("proof_id"));
	}

	// ==================== the landlord's record ====================

	/** Whoever has the record first decides: a completion behind a stop is refused, a stop behind a completion reads its result. */
	@Test
	void complete_vsStop_bothOrders() throws Exception {
		Ready stopped = ready("Race Stop");
		assertClosedDuring(stopped, () -> paperOwners().stopAll(stopped.recordId()));

		Ready completed = ready("Race Stop Too");
		Future<Result> completion;
		// It has its connection before the completion waits, and the completion waits 3 seconds at most
		CompletableFuture<Void> connected = new CompletableFuture<>();
		CompletableFuture<Void> go = new CompletableFuture<>();
		Future<String> read = executor.submit(() -> new TransactionTemplate(transactionManager).execute(status -> {
			connected.complete(null);
			go.orTimeout(60, TimeUnit.SECONDS).join();
			lockRecord(completed.recordId());
			String result = (String) intakeRow(completed.leadId()).get("status");
			paperOwners().stopAll(completed.recordId());
			return result;
		}));
		connected.get(60, TimeUnit.SECONDS);
		try (Hold trail = new Hold(() -> jdbc.execute("lock table inventory_intake_events in share mode"))) {
			completion = executor.submit(completed.completion());
			awaitWaiters(1);
			go.complete(null);
			awaitWaiters(2);
		}
		assertCompleted(completed.leadId(), completion.get(60, TimeUnit.SECONDS));
		assertEquals("COMPLETED", read.get(60, TimeUnit.SECONDS));
	}

	/** The account that confirmed before the lead went to paper withdraws, beside the completion. */
	private Callable<Result> accountLeaves(Passed passed, String phone) throws Exception {
		TestUser account = owner();
		Issued issued = onAccountPath(() -> proved(passed, account));
		recorded(passed.leadId(), NAME, phone);
		accepted(manager, passed.leadId());
		readyToComplete(passed);
		return () -> withdraw(account, issued.requestId(), passwordOf(account));
	}

	/** The lock of the lead orders them: a completion behind the account's word stores nothing, one before it stays and stops. */
	@Test
	void complete_vsAccountsTry_bothOrders() throws Exception {
		Passed left = house(unique("Race Account Left"));
		Callable<Result> leaves = accountLeaves(left, recordPhone());
		Ready refused = readyOn(left.leadId());
		List<Object> before = writtenBy(left.leadId());
		Answers leftFirst = inOrder(left.leadId(), leaves, refused.completion());
		assertEquals(204, leftFirst.first().status(), leftFirst.first().rawBody());
		assertRefused(409, CLOSED, leftFirst.second());
		assertNull(intakeRow(left.leadId()).get("proof_id"));
		assertEquals(before.getFirst(), intakeRow(left.leadId()));
		assertEquals(before.subList(3, before.size()), writtenBy(left.leadId()).subList(3, before.size()));

		Passed stayed = house(unique("Race Account Left Too"));
		Callable<Result> leavesLater = accountLeaves(stayed, recordPhone());
		Ready completed = readyOn(stayed.leadId());
		Answers completedFirst = inOrder(stayed.leadId(), completed.completion(), leavesLater);
		assertEquals(200, completedFirst.first().status(), completedFirst.first().rawBody());
		assertEquals("COMPLETED", intakeRow(stayed.leadId()).get("status"));
		assertEquals(204, completedFirst.second().status(), completedFirst.second().rawBody());
		assertNotNull(proofRow(intakeRow(stayed.leadId()).get("proof_id")).get("withdrawn_at"));
		assertPaperState("PROPERTY_PAUSED", stayed.leadId());
		assertFalse(usable(stayed.leadId()));
	}

	@Test
	void complete_vsRecheckMark_storesNothing() throws Exception {
		Ready ready = ready("Race Recheck");

		assertClosedDuring(ready, () -> paperOwners().recheck(ready.recordId(), Instant.now()));
	}

	@Test
	void complete_recordHeld_409After3s() throws Exception {
		Ready ready = ready("Race Record Held");
		List<Object> before = writtenBy(ready.leadId());
		long started = System.nanoTime();

		try (Hold record = new Hold(() -> lockRecord(ready.recordId()))) {
			assertRefused(409, "CONCURRENT_MODIFICATION", ready.completion().call());
		}

		assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(20), "it waits 3 seconds, not for the holder");
		assertEquals(before, writtenBy(ready.leadId()));
		assertCompleted(ready.leadId(), ready.completion().call());
	}

	/** One landlord with two homes: a completion shares the record, here with one that is still open on another connection. */
	@Test
	void complete_twoLeadsOneRecord_bothOk() throws Exception {
		String phone = recordPhone();
		Ready first = ready("Race One Landlord", phone);
		String elsewhere = ready("Race One Landlord", phone).leadId();
		jdbc.update("update inventory_intakes set ward_code = ? where lead_id = ?", SurveyApiTestSupport.OTHER_WARD, elsewhere);
		Ready second = readyOn(elsewhere);
		assertEquals(first.recordId(), second.recordId());

		try (Hold completing = new Hold("select id from landlord_parties where id = ? for share", first.recordId())) {
			Future<Result> one = executor.submit(first.completion());
			Future<Result> two = executor.submit(second.completion());
			assertCompleted(first.leadId(), one.get(60, TimeUnit.SECONDS));
			assertCompleted(second.leadId(), two.get(60, TimeUnit.SECONDS));
		}
	}

	// ==================== a withdrawal under the record's lock ====================

	/** What the landlord takes back here is read again once the record is held, not as it was read before. */
	@Test
	void complete_vsWithdrawalHere_readsTheEvidenceUnderTheLock() throws Exception {
		Ready ready = ready("Race Withdrawal");
		String proof = proofInForce(ready.leadId());

		assertClosedDuring(ready, () -> paperOwners().withdraw(proof, Instant.now()));
	}

	/** The landlord takes back the home itself, on the lead that it was completed on, while another lead is linked to it. */
	@Test
	void complete_vsStopOfTheHome_readsItUnderTheLock() throws Exception {
		String phone = recordPhone();
		Passed first = house(unique("Race Home"));
		String home = completedOnPaper(first, NAME, phone).path("propertyId").asString();
		Passed second = house(streetOf(home));
		acceptedEvidence(second, NAME, phone);
		readyToLink(second, home);
		Ready link = readyOn(second.leadId());
		String proofOfTheHome = proofInForce(first.leadId());

		assertClosedDuring(link, () -> paperOwners().withdraw(proofOfTheHome, Instant.now()));
	}

	@Test
	void restore_vsStop_storesNothing() throws Exception {
		Passed passed = house(unique("Race Restoration"));
		String lead = passed.leadId();
		completedOnPaper(passed, NAME, recordPhone());
		String record = partyOf(lead);
		paperOwners().withdraw(proofInForce(lead), Instant.now().minusSeconds(3600));
		paperOwners().accepted(intakeId(lead), record, Instant.now().minusSeconds(60));
		Map<String, Object> body = Map.of("expectedVersion", versionOf(sale, lead));
		List<Object> before = writtenBy(lead);

		Result answer = during(record, () -> paperOwners().stopAll(record),
				() -> api.post(sale, base(lead) + "/restoration", body));

		assertRefused(409, CLOSED, answer);
		assertEquals(before, writtenBy(lead));
	}

	// ==================== the lead ====================

	private Callable<Result> cancelling(String leadId) throws Exception {
		Map<String, Object> body = cancellation(checkContextOk(manager, leadId));
		return () -> cancelPaper(manager, leadId, body);
	}

	@Test
	void complete_vsCancel_bothOrders() throws Exception {
		Ready cancelled = ready("Race Cancel");
		int homes = count("select count(*) from properties");
		Answers cancelledFirst = inOrder(cancelled.leadId(), cancelling(cancelled.leadId()), cancelled.completion());
		SurveyApiTestSupport.ok(cancelledFirst.first());
		assertRefused(409, CLOSED, cancelledFirst.second());
		assertNull(intakeRow(cancelled.leadId()).get("proof_id"));
		assertEquals(homes, count("select count(*) from properties"));

		Ready completed = ready("Race Cancel Too");
		Answers completedFirst = inOrder(completed.leadId(), completed.completion(), cancelling(completed.leadId()));
		assertCompleted(completed.leadId(), completedFirst.first());
		assertRefused(409, "INTAKE_STATE", completedFirst.second());
		assertNull(evidenceInForce(completed.leadId()).get("cancelled_at"));
	}

	@Test
	void complete_vsReassignment_paper_storesNothing() throws Exception {
		Ready ready = ready("Race Reassignment");
		String lead = ready.leadId();
		Map<String, Object> assignment = Map.of("assigneeUserId", otherSale.userId(), "expectedVersion", survey.version(lead));
		List<Object> before = writtenBy(lead);

		Answers reassignedFirst = inOrder(lead, () -> api.post(leader, LEADS + "/" + lead + "/assign", assignment),
				ready.completion());

		SurveyApiTestSupport.ok(reassignedFirst.first());
		assertRefused(404, "NOT_FOUND", reassignedFirst.second());
		assertEquals(before, writtenBy(lead));
	}
}
