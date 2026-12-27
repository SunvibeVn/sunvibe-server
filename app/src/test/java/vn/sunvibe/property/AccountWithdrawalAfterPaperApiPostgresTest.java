package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * An account that withdraws after its lead went to paper (property-create paper-owner spec 4.7, PL-43, PL-44): its word moves
 * the time a call has to come after, for the acceptance, the completion and the restoration. Needs Docker.
 */
class AccountWithdrawalAfterPaperApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Rút Lời";
	private static final String CLOSED = "OWNER_PROOF_REQUIRED";

	@Override
	String phonePrefix() {
		return "0793";
	}

	/** A lead on which this account confirmed, before the Sale recorded evidence on paper that names this phone. */
	private record OnPaper(Passed passed, TestUser account, String requestId, String accountProof, String phone) {

		String leadId() {
			return passed.leadId();
		}
	}

	private OnPaper wentToPaper(Passed passed, String phone) throws Exception {
		TestUser account = owner();
		Issued issued = onAccountPath(() -> proved(passed, account));
		String proof = proofIdOf(passed.leadId());
		recorded(passed.leadId(), NAME, phone);
		return new OnPaper(passed, account, issued.requestId(), proof, phone);
	}

	private OnPaper wentToPaper(String text) throws Exception {
		return wentToPaper(house(unique(text)), recordPhone());
	}

	/** The same, with its evidence accepted. */
	private OnPaper checkedOnPaper(Passed passed, String phone) throws Exception {
		OnPaper lead = wentToPaper(passed, phone);
		accepted(manager, lead.leadId());
		return lead;
	}

	private OnPaper checkedOnPaper(String text) throws Exception {
		return checkedOnPaper(house(unique(text)), recordPhone());
	}

	private OnPaper completedOnPaper(String text) throws Exception {
		OnPaper lead = checkedOnPaper(text);
		readyToComplete(lead.passed());
		completed(lead.leadId());
		return lead;
	}

	private Result withdrawal(OnPaper lead) throws Exception {
		return withdraw(lead.account(), lead.requestId(), passwordOf(lead.account()));
	}

	private Instant withdrawnAt(OnPaper lead) {
		Timestamp at = (Timestamp) proofRow(lead.accountProof()).get("withdrawn_at");
		return at == null ? null : at.toInstant();
	}

	/** The account withdraws; answers the time that is stored. */
	private Instant withdrew(OnPaper lead) throws Exception {
		Result answer = withdrawal(lead);
		assertEquals(204, answer.status(), answer.rawBody());
		return withdrawnAt(lead);
	}

	/** The events of an account's withdrawal on every row of the lead, the oldest first. */
	private List<Map<String, Object>> eventsOf(String leadId) {
		return jdbc.queryForList("select e.* from inventory_intake_events e join inventory_intakes i on i.id = e.intake_id"
				+ " where i.lead_id = ? and e.action = 'OWNER_WITHDRAWN' order by e.occurred_at, e.id", leadId);
	}

	/** What the lead has besides the account's proof and the events. */
	private List<Object> besidesTheAccount(String leadId) {
		return List.of(jdbc.queryForList("select * from inventory_intakes where lead_id = ? order by id", leadId),
				jdbc.queryForList("select * from inventory_owner_proofs where lead_id = ? and party_id is not null order by id", leadId),
				jdbc.queryForList("select r.* from inventory_owner_requests r join inventory_intakes i on i.id = r.intake_id"
						+ " where i.lead_id = ? order by r.id", leadId),
				jdbc.queryForList("select * from owner_lead_activities where lead_id = ? order by id", leadId));
	}

	private Instant earliestContact(String leadId) throws Exception {
		return Instant.parse(checkContextOk(manager, leadId).path("earliestContactAfter").asString());
	}

	private String evidenceState(String leadId) throws Exception {
		return blockOk(sale, leadId).path("paperOwner").path("state").asString();
	}

	private List<Integer> homes() {
		return List.of(count("select count(*) from properties"), count("select count(*) from units"),
				count("select count(*) from property_ownerships"), count("select last_value from property_intake_code_seq"));
	}

	/** Neither a home nor anything on the lead comes of this command; the History has no entry of it either. */
	private void assertClosed(OnPaper lead, Callable<Result> command) throws Exception {
		List<Integer> homes = homes();
		List<Object> lines = besidesTheAccount(lead.leadId());

		assertNothingStored(409, CLOSED, lead.leadId(), command);

		assertEquals(homes, homes());
		assertEquals(lines, besidesTheAccount(lead.leadId()));
	}

	// ==================== what the account's word writes ====================

	@Test
	void withdraw_afterPaper_movesTheStop() throws Exception {
		OnPaper lead = wentToPaper("Word Moves");
		Map<String, Object> before = proofRow(lead.accountProof());
		assertNotNull(before.get("voided_at"));
		assertNull(before.get("withdrawn_at"));
		List<Object> besides = besidesTheAccount(lead.leadId());
		JsonNode block = blockOk(sale, lead.leadId());

		Instant at = withdrew(lead);

		assertNotNull(at);
		assertEquals(with(before, "withdrawn_at", Timestamp.from(at)), proofRow(lead.accountProof()));
		List<Map<String, Object>> events = eventsOf(lead.leadId());
		assertEquals(1, events.size());
		assertEquals(Timestamp.from(at), events.getFirst().get("occurred_at"));
		assertNull(events.getFirst().get("actor_user_id"));
		assertEquals(1, notices(lead.account(), "OWNER_WITHDRAWN"));
		assertEquals(besides, besidesTheAccount(lead.leadId()));
		assertEquals(block, blockOk(sale, lead.leadId()), "nothing tells the assignee");
		assertEquals(at, earliestContact(lead.leadId()));
	}

	@Test
	void withdraw_afterPaper_again_movesOnMailsOnce() throws Exception {
		OnPaper lead = wentToPaper("Word Again");
		Instant first = withdrew(lead);

		Instant second = withdrew(lead);

		assertTrue(second.isAfter(first));
		assertEquals(List.of(Timestamp.from(first), Timestamp.from(second)),
				eventsOf(lead.leadId()).stream().map(event -> event.get("occurred_at")).toList());
		assertEquals(1, notices(lead.account(), "OWNER_WITHDRAWN"));
		assertEquals(second, earliestContact(lead.leadId()));
	}

	/** It withdrew while its confirmation was in force; after that the lead went to paper. */
	@Test
	void withdraw_ownWithdrawalThenPaper_again_moves() throws Exception {
		Passed passed = house(unique("Word After Its Own"));
		TestUser account = owner();
		Issued issued = onAccountPath(() -> proved(passed, account));
		OnPaper lead = new OnPaper(passed, account, issued.requestId(), proofIdOf(passed.leadId()), recordPhone());
		Instant own = withdrew(lead);
		assertRefused(404, "NOT_FOUND", withdrawal(lead));
		recorded(lead.leadId(), NAME, lead.phone());

		Instant again = withdrew(lead);

		assertTrue(again.isAfter(own));
		assertEquals(2, eventsOf(lead.leadId()).size());
		assertEquals(1, notices(account, "OWNER_WITHDRAWN"));
	}

	/** The evidence stands on the row of a new survey; the account confirmed on the one before. */
	@Test
	void withdraw_afterPaper_newSurveyRow_moves() throws Exception {
		Passed passed = house(unique("Word On A New Survey"));
		TestUser account = owner();
		Issued issued = onAccountPath(() -> proved(passed, account));
		String proof = proofIdOf(passed.leadId());
		Passed surveyed = newSurvey(passed, "Word On A New Survey");
		selected(surveyed.leadId(), surveyed.spaceIds());
		recorded(surveyed.leadId(), NAME, recordPhone());
		OnPaper lead = new OnPaper(surveyed, account, issued.requestId(), proof, null);
		assertNotEquals(intakeId(lead.leadId()), proofRow(proof).get("intake_id"));

		Instant at = withdrew(lead);

		assertEquals(at, earliestContact(lead.leadId()));
		assertEquals(1, eventsOf(lead.leadId()).size());
		assertEquals("AWAITING_OWNER", intakeRow(lead.leadId()).get("status"));
	}

	/**
	 * The lead had evidence on paper before its new survey, and there an account confirmed that has lost a way to sign in since: its
	 * confirmation still stands on the row, as confirmed or as a later command left the row, and ends with all that hangs on it.
	 */
	@Test
	void withdraw_confirmationStillOnItsRow_endsWhole() throws Exception {
		for (String status : List.of("OWNER_CONFIRMED", "DRAFT")) {
			Passed before = selectedHouse("Word Still There " + status);
			recorded(before.leadId(), NAME, recordPhone());
			TestUser account = owner();
			Passed passed = newSurvey(before, "Word Still There " + status);
			Issued issued = onAccountPath(() -> proved(passed, account));
			String proof = proofIdOf(passed.leadId());
			jdbc.update("update inventory_owner_proofs set sign_in_losses = sign_in_losses + 1 where id = ?", proof);
			jdbc.update("update inventory_intakes set status = ? where id = ?", status, intakeId(passed.leadId()));
			assertNotNull(snapshotOf(issued.requestId()));

			withdrew(new OnPaper(passed, account, issued.requestId(), proof, null));

			assertNotNull(proofRow(proof).get("withdrawn_at"));
			assertNull(snapshotOf(issued.requestId()));
			assertEquals("DRAFT", intakeRow(passed.leadId()).get("status"));
			assertEquals(1, eventsOf(passed.leadId()).size());
			assertEquals(1, notices(account, "OWNER_WITHDRAWN"));
		}
	}

	/** The same after the intake was completed: the result stays and stands still, and the History tells it without a name. */
	@Test
	void withdraw_confirmationOfTheResult_endsWhole() throws Exception {
		Passed before = selectedHouse("Word On A Result Before");
		recorded(before.leadId(), NAME, recordPhone());
		TestUser account = owner();
		Passed passed = newSurvey(before, "Word On A Result");
		onAccountPath(() -> createdHouse(passed, account));
		String leadId = passed.leadId();
		Map<String, Object> completed = intakeRow(leadId);
		String proof = (String) completed.get("proof_id");
		String request = (String) proofRow(proof).get("request_id");
		jdbc.update("update inventory_owner_proofs set sign_in_losses = sign_in_losses + 1 where id = ?", proof);

		withdrew(new OnPaper(passed, account, request, proof, null));

		assertNotNull(proofRow(proof).get("withdrawn_at"));
		assertNull(snapshotOf(request));
		Map<String, Object> after = intakeRow(leadId);
		assertEquals("COMPLETED", after.get("status"));
		assertEquals(proof, after.get("proof_id"));
		assertEquals(((Number) completed.get("version")).longValue() + 1, ((Number) after.get("version")).longValue());
		List<Map<String, Object>> entries = suspensionsInHistory(leadId);
		assertEquals(1, entries.size());
		assertNull(entries.getFirst().get("actor_user_id"));
		assertEquals(1, eventsOf(leadId).size());
		assertEquals(1, notices(account, "OWNER_WITHDRAWN"));
	}

	private String snapshotOf(String requestId) {
		return jdbc.queryForObject("select display_snapshot from inventory_owner_requests where id = ?", String.class, requestId);
	}

	private int wrongPasswords(TestUser account) {
		return count("select reauth_failed_attempts from users where id = ?", account.userId());
	}

	@Test
	void withdraw_afterPaper_wrongPassword_counts() throws Exception {
		OnPaper lead = wentToPaper("Word Wrong Password");

		assertRefused(400, "VALIDATION_FAILED", withdraw(lead.account(), lead.requestId(), "wrong-password"));

		assertEquals(1, wrongPasswords(lead.account()));
		assertNull(withdrawnAt(lead));
		assertEquals(0, eventsOf(lead.leadId()).size());
	}

	@Test
	void withdraw_afterPaper_foreignAccount_404() throws Exception {
		OnPaper lead = wentToPaper("Word Of Another");
		TestUser stranger = owner();

		assertRefused(404, "NOT_FOUND", withdraw(stranger, lead.requestId(), passwordOf(stranger)));

		assertNull(withdrawnAt(lead));
		assertEquals(0, notices(stranger, "OWNER_WITHDRAWN"));
	}

	/** An account that never confirmed, or whose confirmation a manager refused, was not the landlord's: as before. */
	@Test
	void withdraw_afterPaper_neverConfirmedOrRefused_404() throws Exception {
		Passed asked = selectedHouse("Word Never Confirmed");
		TestUser account = owner();
		Issued issued = onAccountPath(() -> issued(asked.leadId(), address(account)));
		recorded(asked.leadId(), NAME, recordPhone());
		assertRefused(404, "NOT_FOUND", withdraw(account, issued.requestId(), passwordOf(account)));

		Passed confirmed = house(unique("Word Refused"));
		TestUser refused = owner();
		Issued ofRefused = onAccountPath(() -> {
			Issued made = proved(confirmed, refused);
			SurveyApiTestSupport.ok(refuse(manager, confirmed.leadId(), proofIdOf(confirmed.leadId()), "Somebody else answered",
					versionOf(manager, confirmed.leadId())));
			return made;
		});
		recorded(confirmed.leadId(), NAME, recordPhone());
		assertRefused(404, "NOT_FOUND", withdraw(refused, ofRefused.requestId(), "wrong-password"));
		assertRefused(404, "NOT_FOUND", withdraw(refused, ofRefused.requestId(), passwordOf(refused)));
		assertEquals(0, wrongPasswords(refused));
		assertEquals(0, eventsOf(asked.leadId()).size() + eventsOf(confirmed.leadId()).size());
	}

	/** The confirmation was in force when the password was checked; a recording commits before the account has the lead. */
	@Test
	void withdraw_recordedBetweenCheckAndLock_204() throws Exception {
		Passed passed = house(unique("Word Between"));
		TestUser account = owner();
		Issued issued = onAccountPath(() -> proved(passed, account));
		OnPaper lead = new OnPaper(passed, account, issued.requestId(), proofIdOf(passed.leadId()), recordPhone());
		String row = intakeId(lead.leadId());
		String party = paperOwners().record(lead.phone());
		Future<Result> late;

		try (Hold recording = new Hold(() -> {
			jdbc.queryForList("select id from owner_leads where id = ? for no key update", lead.leadId());
			voided(lead.accountProof());
			paperOwners().waiting(row, party);
		})) {
			late = executor.submit(() -> withdrawal(lead));
			awaitWaiters(1);
		}

		Result answer = late.get(60, TimeUnit.SECONDS);
		assertEquals(204, answer.status(), answer.rawBody());
		assertNotNull(withdrawnAt(lead));
		assertNotNull(proofRow(lead.accountProof()).get("voided_at"));
		assertEquals("AWAITING_OWNER", intakeRow(lead.leadId()).get("status"));
		assertEquals("CHECK_REQUIRED", evidenceState(lead.leadId()));
	}

	/** The result goes on; what moves is the time that the next call has to come after. */
	@Test
	void withdraw_afterPaperResult_stopTimeOnly() throws Exception {
		OnPaper lead = completedOnPaper("Word After A Result");
		List<Object> besides = besidesTheAccount(lead.leadId());

		Instant at = withdrew(lead);

		assertEquals(besides, besidesTheAccount(lead.leadId()));
		assertTrue(usable(lead.leadId()));
		assertEquals("CHECKED", evidenceState(lead.leadId()));
		assertEquals(at, Instant.parse(checkContextOk(manager, lead.leadId()).path("accountWithdrawnAt").asString()));
		recorded(lead.leadId(), NAME, lead.phone());
		assertEquals(at, earliestContact(lead.leadId()));
	}

	// ==================== the acceptance, the recording and the block ====================

	@Test
	void accept_callBeforeAccountsTry_refused() throws Exception {
		OnPaper lead = wentToPaper("Accept Before The Word");
		Instant at = withdrew(lead);
		Map<String, Object> body = meeting(checkContextOk(manager, lead.leadId()));

		for (Instant tooEarly : List.of(at.minusSeconds(60), at)) {
			assertNothingStored(400, "PAPER_CHECK_INCOMPLETE", lead.leadId(),
					() -> accept(manager, lead.leadId(), with(body, "contactedAt", tooEarly.toString())), "contactedAt");
		}

		assertEquals("OWNER_CONFIRMED", acceptedRightNow(manager, lead.leadId()).path("status").asString());
	}

	/** While the evidence stands nothing is recorded over it; after the account's word it is recorded again. */
	@Test
	void record_afterAnAccountsTry_ok() throws Exception {
		OnPaper lead = checkedOnPaper("Record After The Word");
		assertRefused(409, "LANDLORD_ALREADY_CHECKED", record(lead.leadId(), NAME, lead.phone()));
		withdrew(lead);

		JsonNode block = recorded(lead.leadId(), NAME, lead.phone());

		assertEquals("AWAITING_OWNER", block.path("status").asString());
		assertEquals("CHECK_REQUIRED", block.path("paperOwner").path("state").asString());
	}

	/** The assignee reads the same state and the same block; only the form is there from then on, where it was not before. */
	private void assertOnlyTheFormShows(OnPaper lead, String state, boolean formBefore) throws Exception {
		ObjectNode before = (ObjectNode) blockOk(sale, lead.leadId());
		assertEquals(state, before.path("paperOwner").path("state").asString(), before.toString());
		assertEquals(formBefore, before.remove("takesEvidence").asBoolean());

		withdrew(lead);

		ObjectNode after = (ObjectNode) blockOk(sale, lead.leadId());
		assertTrue(after.remove("takesEvidence").asBoolean());
		assertEquals(before, after);
	}

	@Test
	void state_accountsTry_showsNothing() throws Exception {
		assertOnlyTheFormShows(checkedOnPaper("State Open Row"), "CHECKED", false);

		OnPaper result = completedOnPaper("State Kept Result");
		String home = (String) intakeRow(result.leadId()).get("result_property_id");
		Passed another = house(streetOf(home));
		acceptedEvidence(another, NAME, result.phone());
		readyToLink(another, home);
		completed(another.leadId());
		OnPaper linking = checkedOnPaper(house(streetOf(home)), result.phone());
		readyToLink(linking.passed(), home);
		Instant stop = Instant.now();
		paperOwners().withdraw(proofInForce(another.leadId()), stop);
		assertOnlyTheFormShows(linking, "PROPERTY_PAUSED", true);

		paperOwners().accepted(intakeId(another.leadId()), partyOf(result.leadId()), stop.plusSeconds(60));
		assertOnlyTheFormShows(result, "CHECKED", false);
	}

	// ==================== the completion and the restoration ====================

	/** A lead of a landlord with a home already, checked and ready to be linked to it. */
	private OnPaper readyToBeLinked(String text) throws Exception {
		String phone = recordPhone();
		String address = unique(text);
		String home = completedOnPaper(house(address), NAME, phone).path("propertyId").asString();
		OnPaper lead = checkedOnPaper(house(address), phone);
		readyToLink(lead.passed(), home);
		return lead;
	}

	@Test
	void complete_afterAccountsTry_409_nothingStored() throws Exception {
		OnPaper creating = checkedOnPaper("Complete A Create");
		readyToComplete(creating.passed());
		for (OnPaper lead : List.of(creating, readyToBeLinked("Complete A Link"))) {
			long version = versionOf(sale, lead.leadId());
			String hash = previewOk(lead.leadId()).path("previewHash").asString();
			withdrew(lead);

			assertClosed(lead, () -> complete(sale, lead.leadId(), version, hash));

			assertNull(intakeRow(lead.leadId()).get("result_property_id"));
		}
	}

	@Test
	void complete_afterAccountsTry_newEvidence_ok() throws Exception {
		OnPaper lead = readyToBeLinked("Complete Checked Again");
		String home = jdbc.queryForObject("select target_property_id from inventory_intakes where id = ?", String.class,
				intakeId(lead.leadId()));
		withdrew(lead);
		recorded(lead.leadId(), NAME, lead.phone());
		acceptedRightNow(manager, lead.leadId());
		readyToLink(lead.passed(), home);

		assertEquals(home, completed(lead.leadId()).path("propertyId").asString());
		assertTrue(usable(lead.leadId()));
	}

	/** Accepted, withdrawn by the account, refused, recorded and checked again, completed. */
	@Test
	void complete_afterAccountsTry_wholeRoad() throws Exception {
		OnPaper lead = checkedOnPaper("Complete The Whole Road");
		readyToComplete(lead.passed());
		String hash = previewOk(lead.leadId()).path("previewHash").asString();
		Instant at = withdrew(lead);
		assertClosed(lead, () -> complete(sale, lead.leadId(), versionOf(sale, lead.leadId()), hash));

		recorded(lead.leadId(), NAME, lead.phone());
		assertEquals(at, earliestContact(lead.leadId()));
		acceptedRightNow(manager, lead.leadId());
		readyToComplete(lead.passed());
		completed(lead.leadId());

		assertEquals(proofInForce(lead.leadId()), intakeRow(lead.leadId()).get("proof_id"));
		assertEquals("CHECKED", evidenceState(lead.leadId()));
		assertTrue(usable(lead.leadId()));
	}

	@Test
	void complete_repeat_afterAccountsTry_storedResult() throws Exception {
		OnPaper lead = checkedOnPaper("Complete Sent Twice");
		readyToComplete(lead.passed());
		long version = versionOf(sale, lead.leadId());
		String hash = previewOk(lead.leadId()).path("previewHash").asString();
		Result first = complete(sale, lead.leadId(), version, hash);
		SurveyApiTestSupport.ok(first);
		withdrew(lead);

		Result second = complete(sale, lead.leadId(), version, hash);

		SurveyApiTestSupport.ok(second);
		assertEquals(first.body(), second.body());
	}

	@Test
	void restore_afterAccountsTry_409() throws Exception {
		OnPaper lead = completedOnPaper("Restore After The Word");
		homeWithdrawn(sale, lead.leadId());
		recorded(lead.leadId(), NAME, lead.phone());
		acceptedRightNow(manager, lead.leadId());
		withdrew(lead);

		assertClosed(lead, () -> sendRestoration(lead.leadId()));

		returned(lead.leadId(), NAME, lead.phone());
		assertTrue(usable(lead.leadId()));
	}
}
