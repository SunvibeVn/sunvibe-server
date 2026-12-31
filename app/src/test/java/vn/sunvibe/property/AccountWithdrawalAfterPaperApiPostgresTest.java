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
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.application.usecase.intake.InventoryIntakeReadinessUseCase;
import vn.sunvibe.property.core.application.usecase.intake.OwnerConfirmationUseCase;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeUseCase;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * An account that withdraws after its lead went to paper (property-create paper-owner spec 4.7, PL-43, PL-44, PL-48): its word
 * moves the time a call has to come after, for the acceptance, the completion and the restoration, and stops the lead's result.
 * Needs Docker.
 */
@Import(StatementCounter.Config.class)
class AccountWithdrawalAfterPaperApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Rút Lời";
	private static final String CLOSED = "OWNER_PROOF_REQUIRED";

	@Autowired
	private InventoryIntakeReadinessUseCase readiness;

	@Autowired
	private UnitIntakeUseCase unitIntakes;

	@Autowired
	private OwnerConfirmationUseCase confirmations;

	@Autowired
	private StatementCounter counter;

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
		return stampOf(lead.accountProof());
	}

	/** When this proof was withdrawn; null when nobody did. */
	private Instant stampOf(String proofId) {
		Timestamp at = (Timestamp) proofRow(proofId).get("withdrawn_at");
		return at == null ? null : at.toInstant();
	}

	/** The proof that the lead's result names; a lead of these tests has one result, and it is its latest row. */
	private String named(OnPaper lead) {
		return (String) intakeRow(lead.leadId()).get("proof_id");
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
		return List.of(besidesTheProofs(leadId), jdbc.queryForList("select * from inventory_owner_proofs where lead_id = ?"
				+ " and party_id is not null order by id", leadId));
	}

	/** The intakes, the requests and the History. */
	private List<Object> besidesTheProofs(String leadId) {
		return List.of(jdbc.queryForList("select * from inventory_intakes where lead_id = ? order by id", leadId),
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

	/** Pin: whoever withdraws on a lead that never went to paper pays for no read about paper. */
	@Test
	void withdraw_noPaper_statementCounts() throws Exception {
		Passed passed = house(unique("Counts No Paper"));
		TestUser account = owner();
		Issued issued = onAccountPath(() -> proved(passed, account));

		String password = passwordOf(account);
		long statements = counter.count(() -> confirmations.withdraw(account.userId(), issued.requestId(), password));

		assertEquals("DRAFT", intakeRow(passed.leadId()).get("status"));
		assertEquals(53, statements);
	}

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

	/**
	 * A manager had checked the account and it withdrew; then the lead went to paper, and a manager ruled that its intake is the
	 * home of this result, which is the same person's.
	 */
	private OnPaper ruledToBeTheHomeOf(String resultLead, OwnerRef homeOwner, String phone) throws Exception {
		Passed passed = house(unique("Word Before A Ruling"));
		TestUser account = owner();
		Issued issued = onAccountPath(() -> checked(passed, account));
		OnPaper lead = new OnPaper(passed, account, issued.requestId(), proofIdOf(passed.leadId()), phone);
		assertEquals("DONE", proofRow(lead.accountProof()).get("owner_check"));
		withdrew(lead);
		recorded(lead.leadId(), NAME, phone);
		acceptedRightNow(manager, lead.leadId());
		String caseId = paperOwners().caseDecided(intakeId(lead.leadId()), (String) intakeRow(resultLead).get("result_property_id"));
		if (!homeOwner.isParty()) {
			paperOwners().answered(caseId, proofInForce(lead.leadId()), homeOwner, "SAME_PERSON");
		}
		return lead;
	}

	/** A ruling goes by whose word was in force when it was made; what the account says later is about its own lead alone. */
	private void assertHomeGoesOn(String resultLead, OnPaper ruled) throws Exception {
		assertTrue(usable(resultLead));
		Instant own = withdrawnAt(ruled);

		Instant again = withdrew(ruled);

		assertTrue(again.isAfter(own));
		assertEquals(again, earliestContact(ruled.leadId()));
		JsonNode readiness = blockOk(leader, resultLead).path("readiness");
		assertTrue(usable(resultLead), readiness.toString());
		assertUnitsReadTheSame(resultLead);
		assertEquals(Timestamp.from(own), proofRow(ruled.accountProof()).get("voided_at"));
	}

	@Test
	void withdraw_againAfterARuling_homeOfARecordGoesOn() throws Exception {
		OnPaper home = completedOnPaper("Ruled Home Of A Record");
		assertHomeGoesOn(home.leadId(), ruledToBeTheHomeOf(home.leadId(), OwnerRef.party(partyOf(home.leadId())), home.phone()));
	}

	@Test
	void withdraw_againAfterARuling_homeOfAnAccountGoesOn() throws Exception {
		Passed home = house(unique("Ruled Home Of An Account"));
		TestUser owner = owner();
		onAccountPath(() -> createdHouse(home, owner));
		assertHomeGoesOn(home.leadId(), ruledToBeTheHomeOf(home.leadId(), OwnerRef.user(owner.userId()), recordPhone()));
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

	// ==================== whose word counts ====================

	/** An account that confirmed twice on one lead and was refused the second time, and its requests, the oldest first. */
	private record Refused(Passed rooms, TestUser account, List<String> requests) {

		String leadId() {
			return rooms.leadId();
		}
	}

	private Refused refusedOnItsSecond(String text) throws Exception {
		Passed rooms = fixture.parts(leader, sale, "WHOLE_BUILDING", unique(text), "P101", "P102");
		Refused refused = new Refused(rooms, owner(), new ArrayList<>());
		for (String room : rooms.spaceIds()) {
			confirms(refused, room);
		}
		SurveyApiTestSupport.ok(onAccountPath(() -> refuse(manager, rooms.leadId(), proofIdOf(rooms.leadId()),
				"Somebody else answered", versionOf(manager, rooms.leadId()))));
		return refused;
	}

	private void confirms(Refused refused, String room) throws Exception {
		refused.requests().add(onAccountPath(() -> proved(refused.leadId(), List.of(room), refused.account())).requestId());
	}

	/** Whichever request it uses: not found, no password is asked, and nothing is stored. */
	private void assertWordOfNobody(Refused refused) throws Exception {
		String lead = refused.leadId();
		String proofs = "select * from inventory_owner_proofs where lead_id = ? order by id";
		List<Map<String, Object>> before = jdbc.queryForList(proofs, lead);
		List<Object> besides = besidesTheAccount(lead);
		for (String request : refused.requests()) {
			assertRefused(404, "NOT_FOUND", withdraw(refused.account(), request, "wrong-password"));
			assertRefused(404, "NOT_FOUND", withdraw(refused.account(), request, passwordOf(refused.account())));
		}
		assertEquals(before, jdbc.queryForList(proofs, lead));
		assertEquals(besides, besidesTheAccount(lead));
		assertEquals(0, wrongPasswords(refused.account()));
		assertEquals(0, eventsOf(lead).size());
		assertEquals(0, notices(refused.account(), "OWNER_WITHDRAWN"));
	}

	/** A manager's refusal is about the account, so an older request of the same account carries its word no further. */
	@Test
	void withdraw_refusedAccount_olderRequest_404() throws Exception {
		Refused refused = refusedOnItsSecond("Refused Older");
		recorded(refused.leadId(), NAME, recordPhone());

		assertWordOfNobody(refused);
	}

	/** Nobody checked what it confirmed after the refusal, so the refusal is still the last word on it. */
	@Test
	void withdraw_refusedAccount_confirmedAgain_404() throws Exception {
		Refused refused = refusedOnItsSecond("Refused Again");
		confirms(refused, refused.rooms().spaceIds().getFirst());
		recorded(refused.leadId(), NAME, recordPhone());

		assertWordOfNobody(refused);
	}

	/** A manager checked the account after the refusal: it is the landlord's again, whichever request it uses. */
	@Test
	void withdraw_refusedAccount_checkedAgain_204() throws Exception {
		Refused refused = refusedOnItsSecond("Refused Checked");
		confirms(refused, refused.rooms().spaceIds().getFirst());
		onAccountPath(() -> {
			String phrase = started(manager, refused.leadId());
			assertEquals(204, enter(refused.account(), refused.requests().getLast(), phrase).status());
			return null;
		});
		recorded(refused.leadId(), NAME, recordPhone());

		for (String request : refused.requests()) {
			Result answer = withdraw(refused.account(), request, passwordOf(refused.account()));
			assertEquals(204, answer.status(), answer.rawBody());
		}

		assertEquals(3, eventsOf(refused.leadId()).size());
	}

	// ==================== a result completed on paper ====================

	/** The result stands still, for want of a landlord who is behind it. */
	private void assertStandsStill(String leadId) throws Exception {
		JsonNode block = blockOk(sale, leadId);
		assertEquals("SUSPENDED", block.path("readiness").path("state").asString(), block.toString());
		assertEquals(Set.of("OWNER_NOT_CONFIRMED"), readinessReasons(block));
		assertFalse(usable(leadId));
	}

	private void assertUnitsReadTheSame(String... leadIds) {
		new UnitIntakeParity(unitIntakes, readiness, jdbc).check(leadIds);
	}

	@Test
	void withdraw_afterPaperResult_resultStops() throws Exception {
		OnPaper lead = completedOnPaper("Result Stops");
		String evidence = named(lead);
		Map<String, Object> ofAccount = proofRow(lead.accountProof());
		Map<String, Object> onPaper = proofRow(evidence);
		Map<String, Object> row = intakeRow(lead.leadId());
		assertEquals("COMPLETED", row.get("status"));
		assertTrue(usable(lead.leadId()));

		Timestamp at = Timestamp.from(withdrew(lead));

		assertEquals(with(ofAccount, "withdrawn_at", at), proofRow(lead.accountProof()));
		assertEquals(with(onPaper, "withdrawn_at", at), proofRow(evidence));
		assertEquals(row, intakeRow(lead.leadId()), "the row and its version stay");
		assertEquals(List.of(at), eventsOf(lead.leadId()).stream().map(event -> event.get("occurred_at")).toList());
		assertEquals(1, notices(lead.account(), "OWNER_WITHDRAWN"));
		assertStandsStill(lead.leadId());
	}

	@Test
	void withdraw_afterPaperResult_resultStops_forUnitsMatches() throws Exception {
		OnPaper lead = completedOnPaper("Result Stops Set");
		assertUnitsReadTheSame(lead.leadId());

		withdrew(lead);

		assertStandsStill(lead.leadId());
		assertUnitsReadTheSame(lead.leadId());
	}

	@Test
	void withdraw_afterPaperResult_again_movesTheStop() throws Exception {
		OnPaper lead = completedOnPaper("Result Stops Again");
		String evidence = named(lead);
		Object version = intakeRow(lead.leadId()).get("version");
		Instant first = withdrew(lead);

		Instant second = withdrew(lead);

		assertTrue(second.isAfter(first));
		assertEquals(second, stampOf(evidence));
		assertEquals(version, intakeRow(lead.leadId()).get("version"));
		assertEquals(2, eventsOf(lead.leadId()).size());
		assertEquals(1, notices(lead.account(), "OWNER_WITHDRAWN"));

		returned(lead.leadId(), NAME, lead.phone());
		assertTrue(usable(lead.leadId()));
		String restoredWith = named(lead);
		assertNotEquals(evidence, restoredWith);

		Instant third = withdrew(lead);

		assertEquals(third, stampOf(restoredWith));
		assertEquals(second, stampOf(evidence), "no result names it any more");
		assertStandsStill(lead.leadId());
	}

	private Map<String, Map<String, Object>> proofsOf(String leadId) {
		Map<String, Map<String, Object>> proofs = new TreeMap<>();
		jdbc.queryForList("select * from inventory_owner_proofs where lead_id = ?", leadId)
				.forEach(proof -> proofs.put((String) proof.get("id"), proof));
		return proofs;
	}

	/**
	 * Two results of one lead stand on paper, one that stands on another account's confirmation, and there is an open row with a
	 * request and an undecided case. The rows are those of accounts, turned into the record's: no road of commands makes them all.
	 */
	@Test
	void withdraw_afterPaperResult_eachResultOnPaper() throws Exception {
		TestUser account = owner();
		Passed first = house(unique("Each Result"));
		onAccountPath(() -> createdHouse(first, account));
		Map<String, Object> firstRow = intakeRow(first.leadId());
		Passed second = oneMoreResult(first, account);
		String secondRow = intakeId(second.leadId());
		Passed ofAnother = oneMoreResult(second, account);
		confirmedBy(owner(), (String) intakeRow(ofAnother.leadId()).get("proof_id"));
		assertEquals(3, count("select count(*) from inventory_intakes where lead_id = ? and status = 'COMPLETED'", first.leadId()));
		Passed open = newSurvey(ofAnother, "Each Result Open");
		selected(open.leadId(), open.spaceIds());
		onAccountPath(() -> issued(open.leadId(), address(owner())));
		String lead = open.leadId();
		PaperOwnerFixture paper = paperOwners();
		paper.pairOpen(intakeId(lead), intakeId(selectedHouse("Each Result Rival").leadId()));
		String record = paper.record(recordPhone());
		Instant called = Instant.now().minusSeconds(3600);
		String ofFirst = paper.paperResultOn((String) firstRow.get("id"), record, called);
		String ofSecond = paper.paperResultOn(secondRow, record, called);
		String named = (String) firstRow.get("proof_id");
		// Newer evidence, which no result names, ended the one that the second result still names
		paper.accepted(secondRow, record, called.plusSeconds(60));
		assertNotNull(proofRow(ofSecond).get("voided_at"));
		Map<String, Map<String, Object>> proofs = proofsOf(lead);
		String cases = "select c.* from inventory_duplicate_cases c join inventory_intakes i on i.id = c.intake_id where i.lead_id = ?";
		List<Map<String, Object>> undecided = jdbc.queryForList(cases, lead);
		assertEquals(1, undecided.size());
		List<Object> besides = besidesTheProofs(lead);

		Timestamp at = Timestamp.from(withdrew(new OnPaper(open, account, (String) proofRow(named).get("request_id"), named, null)));

		for (String stamped : List.of(named, ofFirst, ofSecond)) {
			proofs.compute(stamped, (id, proof) -> with(proof, "withdrawn_at", at));
		}
		assertEquals(proofs, proofsOf(lead));
		assertEquals(undecided, jdbc.queryForList(cases, lead));
		assertEquals(besides, besidesTheProofs(lead));
	}

	/**
	 * A confirmation on a later row of the lead, live or one that nothing can use any more, ends as it always did, and the result
	 * on paper stops with it. No command leads here: recording ends the confirmation, and a lead with a result on paper takes no
	 * account's request. So the result is turned into one on paper while the confirmation is in force.
	 */
	@Test
	void withdraw_afterPaperResult_confirmationInForce_resultStops() throws Exception {
		for (boolean live : List.of(true, false)) {
			TestUser account = owner();
			Passed first = house(unique("Confirmed Beside " + live));
			onAccountPath(() -> createdHouse(first, account));
			String result = intakeId(first.leadId());
			Passed later = newSurvey(first, "Confirmed Beside Later " + live);
			Issued issued = onAccountPath(() -> proved(later, account));
			String lead = later.leadId();
			String confirmation = jdbc.queryForObject("select id from inventory_owner_proofs where request_id = ?", String.class,
					issued.requestId());
			String evidence = paperOwners().paperResultOn(result, paperOwners().record(recordPhone()), Instant.now().minusSeconds(3600));
			String undecided = paperOwners().pairOpen(intakeId(lead), intakeId(selectedHouse("Confirmed Rival " + live).leadId()));
			if (!live) {
				jdbc.update("update inventory_owner_proofs set sign_in_losses = sign_in_losses + 1 where id = ?", confirmation);
			}
			String ofResult = "select * from inventory_intakes where id = ?";
			Map<String, Object> completed = jdbc.queryForMap(ofResult, result);
			assertEquals("COMPLETED", completed.get("status"));
			long version = ((Number) intakeRow(lead).get("version")).longValue();

			Instant at = withdrew(new OnPaper(later, account, issued.requestId(), confirmation, null));

			assertEquals(at, stampOf(evidence));
			assertEquals(completed, jdbc.queryForMap(ofResult, result));
			assertEquals("DRAFT", intakeRow(lead).get("status"));
			assertEquals(version + 1, ((Number) intakeRow(lead).get("version")).longValue());
			assertNull(snapshotOf(issued.requestId()));
			assertEquals("CLOSED", jdbc.queryForObject("select status from inventory_duplicate_cases where id = ?", String.class,
					undecided));
			assertEquals(1, eventsOf(lead).size());
			assertEquals(1, notices(account, "OWNER_WITHDRAWN"));
			assertEquals(List.of(), suspensionsInHistory(lead));
		}
	}

	/**
	 * A manager refused the account, and nobody has checked what it confirmed after that. That confirmation is in force, so it
	 * ends as it always did; the result on paper goes on. No command leads here, as above.
	 */
	@Test
	void withdraw_refusedAccount_confirmationInForce_resultGoesOn() throws Exception {
		Passed first = house(unique("Refused In Force"));
		onAccountPath(() -> createdHouse(first, owner()));
		String result = intakeId(first.leadId());
		Passed later = newSurvey(first, "Refused In Force Later");
		String lead = later.leadId();
		TestUser account = owner();
		Issued issued = onAccountPath(() -> {
			proved(later, account);
			SurveyApiTestSupport.ok(refuse(manager, lead, proofIdOf(lead), "Somebody else answered", versionOf(manager, lead)));
			Issued again = issued(lead, address(account));
			confirmed(account, again);
			return again;
		});
		String confirmation = proofIdOf(lead);
		String evidence = paperOwners().paperResultOn(result, paperOwners().record(recordPhone()), Instant.now().minusSeconds(3600));
		String ofResult = "select * from inventory_intakes where id = ?";
		Map<String, Object> completed = jdbc.queryForMap(ofResult, result);
		Map<String, Object> onPaper = proofRow(evidence);

		Instant at = withdrew(new OnPaper(later, account, issued.requestId(), confirmation, null));

		assertNotNull(at);
		assertEquals("DRAFT", intakeRow(lead).get("status"));
		assertEquals(completed, jdbc.queryForMap(ofResult, result));
		assertEquals(onPaper, proofRow(evidence));
	}

	/** Whoever never confirmed here, or was refused by a manager, stops no result either. */
	@Test
	void withdraw_afterPaperResult_neverConfirmedOrRefused_404() throws Exception {
		Passed asked = selectedHouse("Result Never Confirmed");
		TestUser account = owner();
		Issued ofAsked = onAccountPath(() -> issued(asked.leadId(), address(account)));
		Passed confirmed = house(unique("Result Refused"));
		TestUser refused = owner();
		Issued ofRefused = onAccountPath(() -> {
			Issued made = proved(confirmed, refused);
			SurveyApiTestSupport.ok(refuse(manager, confirmed.leadId(), proofIdOf(confirmed.leadId()), "Somebody else answered",
					versionOf(manager, confirmed.leadId())));
			return made;
		});
		for (Passed passed : List.of(asked, confirmed)) {
			recorded(passed.leadId(), NAME, recordPhone());
			accepted(manager, passed.leadId());
			readyToComplete(passed);
			completed(passed.leadId());
		}

		assertRefused(404, "NOT_FOUND", withdraw(account, ofAsked.requestId(), passwordOf(account)));
		assertRefused(404, "NOT_FOUND", withdraw(refused, ofRefused.requestId(), passwordOf(refused)));

		for (Passed passed : List.of(asked, confirmed)) {
			assertEquals(0, count("select count(*) from inventory_owner_proofs where lead_id = ? and withdrawn_at is not null",
					passed.leadId()));
			assertEquals(0, eventsOf(passed.leadId()).size());
			assertTrue(usable(passed.leadId()));
		}
	}

	/** Another lead of the same landlord with a result on the home of this one. */
	private String anotherLeadOfTheHome(OnPaper lead) throws Exception {
		String home = (String) intakeRow(lead.leadId()).get("result_property_id");
		Passed another = house(streetOf(home));
		acceptedEvidence(another, NAME, lead.phone());
		readyToLink(another, home);
		completed(another.leadId());
		return another.leadId();
	}

	@Test
	void withdraw_afterPaperResult_otherLeads() throws Exception {
		OnPaper lead = completedOnPaper("Result Other Leads");
		String other = anotherLeadOfTheHome(lead);
		Map<String, Object> row = intakeRow(other);
		assertTrue(usable(other));

		Instant at = withdrew(lead);

		assertFalse(usable(other));
		assertTrue(blockOk(leader, other).path("readiness").toString().contains("PROPERTY_STOP"));
		assertEquals("PROPERTY_PAUSED", evidenceState(other));
		assertEquals(row, intakeRow(other));
		recorded(other, NAME, lead.phone());
		Map<String, Object> met = meeting(checkContextOk(manager, other));
		for (Instant tooEarly : List.of(at.minusSeconds(60), at)) {
			assertNothingStored(400, "PAPER_CHECK_INCOMPLETE", other,
					() -> accept(manager, other, with(met, "contactedAt", tooEarly.toString())), "contactedAt");
		}
		assertFalse(usable(other));

		acceptedRightNow(manager, other);

		// The home goes on; this result still names the evidence that the new one took the place of
		assertStandsStill(other);
		assertFalse(blockOk(leader, other).path("readiness").toString().contains("PROPERTY_STOP"));
		SurveyApiTestSupport.ok(sendRestoration(other));
		assertTrue(usable(other));
		assertStandsStill(lead.leadId());
	}

	@Test
	void withdraw_afterPaperResult_otherLeads_forUnitsMatches() throws Exception {
		OnPaper lead = completedOnPaper("Result Other Leads Set");
		String other = anotherLeadOfTheHome(lead);

		withdrew(lead);

		assertFalse(usable(other));
		assertUnitsReadTheSame(lead.leadId(), other);
		recorded(lead.leadId(), NAME, lead.phone());
		assertFalse(usable(other));

		acceptedRightNow(manager, lead.leadId());

		assertTrue(usable(other));
		assertStandsStill(lead.leadId());
		assertUnitsReadTheSame(lead.leadId(), other);
	}

	/** Nobody of the staff recorded anything, so nothing says that somebody did (PL-31). */
	@Test
	void withdraw_afterPaperResult_noHistoryNoStaffRow() throws Exception {
		OnPaper lead = completedOnPaper("Result No Entry");
		String record = partyOf(lead.leadId());
		List<String> ofRecord = historyOf(record);
		Map<String, Object> landlord = party(record);
		List<Object> besides = besidesTheProofs(lead.leadId());
		String log = "select count(*) from inventory_access_logs where lead_id = ?";
		int logged = count(log, lead.leadId());

		withdrew(lead);

		assertEquals(logged, count(log, lead.leadId()));
		assertEquals(besides, besidesTheProofs(lead.leadId()));
		assertEquals(List.of(), suspensionsInHistory(lead.leadId()));
		assertEquals(List.of(), withdrawalsOf(lead.leadId()));
		assertEquals(ofRecord, historyOf(record));
		assertEquals(landlord, party(record));
		JsonNode list = withdrawalsOk(manager, lead.leadId()).path("withdrawals");
		assertEquals(0, list.path("total").asInt(-1), list.toString());
	}

	/** Stopped by the account, recorded again, an earlier call refused, the landlord asked and met, restored. */
	@Test
	void withdraw_afterPaperResult_wholeRoad() throws Exception {
		OnPaper lead = completedOnPaper("Result Whole Road");
		String leadId = lead.leadId();
		Instant at = withdrew(lead);
		assertStandsStill(leadId);
		recorded(leadId, NAME, lead.phone());

		JsonNode context = checkContextOk(manager, leadId);
		assertEquals(at, Instant.parse(context.path("earliestContactAfter").asString()));
		assertEquals(at, Instant.parse(context.path("accountWithdrawnAt").asString()));
		assertTrue(context.path("returnAfterWithdrawal").path("ownHome").asBoolean(false), context.toString());
		assertNothingStored(400, "PAPER_CHECK_INCOMPLETE", leadId,
				() -> accept(manager, leadId, with(meeting(context), "contactedAt", at.toString())), "contactedAt");
		Map<String, Object> notAsked = with(meeting(context), "contactedAt", Instant.now().toString());
		notAsked.remove("stillWantsAdvertising");
		assertNothingStored(400, "PAPER_CHECK_INCOMPLETE", leadId, () -> accept(manager, leadId, notAsked), "stillWantsAdvertising");

		acceptedRightNow(manager, leadId);
		assertStandsStill(leadId);
		SurveyApiTestSupport.ok(sendRestoration(leadId));

		assertEquals(proofInForce(leadId), named(lead));
		assertEquals("CHECKED", evidenceState(leadId));
		assertTrue(usable(leadId));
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
		String another = anotherLeadOfTheHome(result);
		OnPaper linking = checkedOnPaper(house(streetOf(home)), result.phone());
		readyToLink(linking.passed(), home);
		paperOwners().withdraw(proofInForce(another), Instant.now());
		assertOnlyTheFormShows(linking, "PROPERTY_PAUSED", true);
	}

	/** The state, in the block and in the landlord's answer. */
	private void assertState(String state, String leadId) throws Exception {
		assertEquals(state, evidenceState(leadId));
		assertEquals(state, landlordOk(sale, leadId).path("state").asString());
	}

	/**
	 * The account withdraws. After that the evidence reads this state, the form is there and the result stands still; every other
	 * field of the block is as before, the version included.
	 */
	private void assertAfterTheWord(String state, OnPaper lead) throws Exception {
		assertOnlyTheStateMoves(state, lead);
		assertStandsStill(lead.leadId());
	}

	private void assertOnlyTheStateMoves(String state, OnPaper lead) throws Exception {
		ObjectNode before = (ObjectNode) blockOk(sale, lead.leadId());

		withdrew(lead);

		assertState(state, lead.leadId());
		ObjectNode after = (ObjectNode) blockOk(sale, lead.leadId());
		assertTrue(after.path("takesEvidence").asBoolean(false), after.toString());
		for (ObjectNode block : List.of(before, after)) {
			block.remove(List.of("takesEvidence", "readiness"));
			((ObjectNode) block.path("paperOwner")).remove("state");
		}
		assertEquals(before, after);
	}

	/** Each line of the table for evidence that an account stopped (spec 5.3). */
	@Test
	void state_resultStoppedByAccount_eachCase() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		OnPaper named = completedOnPaper("Stopped Named");
		String home = (String) intakeRow(named.leadId()).get("result_property_id");
		String record = partyOf(named.leadId());
		for (int i = 0; i < 2; i++) {
			assertAfterTheWord("PROPERTY_PAUSED", named);
		}
		paper.recheck(record, Instant.now());
		assertState("RECHECK_REQUIRED", named.leadId());
		paper.stopAll(record);
		assertState("STOPPED", named.leadId());

		OnPaper kept = completedOnPaper("Stopped Kept");
		String another = anotherLeadOfTheHome(kept);
		Instant stop = Instant.now();
		paper.withdraw(proofInForce(another), stop);
		paper.accepted(intakeId(another), partyOf(kept.leadId()), stop.plusSeconds(60));
		assertState("CHECKED", kept.leadId());
		assertAfterTheWord("PROPERTY_PAUSED", kept);

		OnPaper answered = completedOnPaper("Stopped Answered");
		String evidence = named(answered);
		String caseId = paper.caseOpen(intakeId(answered.leadId()), home, "ADDRESS");
		paper.ruledSame(caseId, null);
		paper.answered(caseId, evidence, OwnerRef.party(record), "OTHER_PERSON");
		jdbc.update("update inventory_owner_proofs set voided_at = (select answered_at from inventory_case_owner_answers where"
				+ " case_id = ?) where id = ?", caseId, evidence);
		assertState("CASE_ANSWERED", answered.leadId());
		assertAfterTheWord("CASE_ANSWERED", answered);
	}

	/** Once staff recorded a withdrawal too, before the account or after it, it reads as one; an older one tells of other evidence. */
	@Test
	void state_resultStoppedByAccount_andByStaff() throws Exception {
		OnPaper staffLater = completedOnPaper("Stopped Staff Later");
		withdrew(staffLater);
		homeWithdrawn(sale, staffLater.leadId());
		assertState("WITHDRAWN", staffLater.leadId());

		OnPaper staffFirst = completedOnPaper("Stopped Staff First");
		homeWithdrawn(sale, staffFirst.leadId());
		assertAfterTheWord("WITHDRAWN", staffFirst);

		OnPaper longAgo = completedOnPaper("Stopped Staff Long Ago");
		homeWithdrawn(sale, longAgo.leadId());
		returned(longAgo.leadId(), NAME, longAgo.phone());
		assertState("CHECKED", longAgo.leadId());
		assertAfterTheWord("PROPERTY_PAUSED", longAgo);
	}

	/** Newer evidence that no result names has no stamp: the stop of the home comes after its call, at the first try as at a repeat. */
	@Test
	void state_resultStoppedByAccount_newerEvidence() throws Exception {
		OnPaper first = completedOnPaper("Stopped Newer First");
		homeWithdrawn(sale, first.leadId());
		OnPaper repeated = completedOnPaper("Stopped Newer Repeated");
		withdrew(repeated);
		for (OnPaper lead : List.of(first, repeated)) {
			recorded(lead.leadId(), NAME, lead.phone());
			acceptedRightNow(manager, lead.leadId());
			assertState("CHECKED", lead.leadId());
			String newer = proofInForce(lead.leadId());
			assertAfterTheWord("PROPERTY_PAUSED", lead);
			assertNull(stampOf(newer));
		}

		OnPaper before = completedOnPaper("Stopped Later Row");
		Passed later = newSurvey(before.passed(), "Stopped Later Row Again");
		selected(later.leadId(), later.spaceIds());
		recorded(later.leadId(), NAME, before.phone());
		acceptedRightNow(manager, later.leadId());
		assertState("CHECKED", later.leadId());
		JsonNode over = blockOk(sale, later.leadId()).path("readiness");
		assertEquals("ENDED", over.path("state").asString());
		assertOnlyTheStateMoves("PROPERTY_PAUSED",
				new OnPaper(later, before.account(), before.requestId(), before.accountProof(), before.phone()));
		assertEquals(over, blockOk(sale, later.leadId()).path("readiness"));

		OnPaper waits = completedOnPaper("Stopped Newer Waits");
		homeWithdrawn(sale, waits.leadId());
		recorded(waits.leadId(), NAME, waits.phone());
		assertAfterTheWord("CHECK_REQUIRED", waits);
		Map<String, Object> early = with(meeting(checkContextOk(manager, waits.leadId())), "contactedAt",
				withdrawnAt(waits).toString());
		assertNothingStored(400, "PAPER_CHECK_INCOMPLETE", waits.leadId(), () -> accept(manager, waits.leadId(), early),
				"contactedAt");
	}

	/**
	 * What the assignee reads is what a stop of everything leaves on this lead once a check on another lead has ended it: field by
	 * field the same, the version included, so nothing tells them of an account (PL-31).
	 */
	@Test
	void state_resultStoppedByAccount_readsLikeALiftedStop() throws Exception {
		List<List<String>> reads = new ArrayList<>();
		for (boolean byAccount : List.of(true, false)) {
			OnPaper lead = completedOnPaper("Reads Like " + byAccount);
			Passed elsewhere = house(unique("Reads Like Elsewhere"));
			completedOnPaper(elsewhere, NAME, lead.phone());
			if (byAccount) {
				withdrew(lead);
			} else {
				String there = elsewhere.leadId();
				everyHomeStopped(manager, there, (String) intakeRow(there).get("proof_id"));
				returned(there, NAME, lead.phone());
			}
			assertState("PROPERTY_PAUSED", lead.leadId());
			List<String> read = new ArrayList<>();
			for (Result answer : List.of(block(sale, lead.leadId()), landlord(sale, lead.leadId()))) {
				read.add(withoutTimes(comparable(answer, lead.passed()).toString()).replace(lead.phone(), "PHONE"));
			}
			reads.add(read);
		}

		assertEquals(reads.getFirst(), reads.getLast());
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
