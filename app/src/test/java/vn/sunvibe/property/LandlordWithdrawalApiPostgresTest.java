package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.application.usecase.intake.InventoryIntakeReadinessUseCase;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeUseCase;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * Staff record that a landlord withdraws one home, or stops all of them (property-create paper-owner spec 4.7; US-9, BR-30),
 * with the switch on. Needs Docker.
 */
class LandlordWithdrawalApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Dừng";
	private static final List<String> STOPPED = List.of("OWNER_NOT_CONFIRMED", "OWNER_NOT_ELIGIBLE");

	@Autowired
	private InventoryIntakeReadinessUseCase readiness;

	@Autowired
	private UnitIntakeUseCase unitIntakes;

	@Override
	String phonePrefix() {
		return "0995";
	}

	/** What the answer says of this lead's work and result; a home stops for others with every result. */
	private static void assertStopped(boolean work, boolean result, int properties, JsonNode answer) {
		Map<String, Object> expected = new LinkedHashMap<>();
		expected.put("workStopped", work);
		expected.put("resultStopped", result);
		expected.put("propertyStoppedForOtherLeads", properties > 0);
		expected.put("properties", properties);
		Map<String, Object> told = new LinkedHashMap<>();
		answer.properties().forEach(field -> told.put(field.getKey(),
				field.getValue().isBoolean() ? field.getValue().asBoolean() : (Object) field.getValue().asInt()));
		assertEquals(expected, told);
	}

	private String waiting(String text) throws Exception {
		String lead = selectedHouse(text).leadId();
		recorded(lead, NAME, recordPhone());
		return lead;
	}

	/** The result of a create, whose landlord was met before now. */
	private Passed result(String text) throws Exception {
		Passed passed = house(unique(text));
		completedOnPaper(passed, NAME, recordPhone());
		return passed;
	}

	/** The result of a create that an account confirmed. */
	private Passed accountResult(String text, TestUser account) throws Exception {
		Passed passed = house(unique(text));
		onAccountPath(() -> createdHouse(passed, account));
		return passed;
	}

	private List<Map<String, Object>> proofsOf(String leadId) {
		return jdbc.queryForList("select * from inventory_owner_proofs where lead_id = ? order by coalesce(recorded_at,"
				+ " confirmed_at), id", leadId);
	}

	// ==================== one home: what ends ====================

	@Test
	void property_endsWaitingEvidence() throws Exception {
		String phone = recordPhone();
		String waiting = selectedHouse("Withdraw Waiting").leadId();
		recorded(waiting, NAME, phone);
		String party = partyOf(waiting);

		assertStopped(true, false, 0, homeWithdrawn(sale, waiting));

		assertEquals("DRAFT", blockOk(sale, waiting).path("status").asString());
		assertEquals("WITHDRAWN", blockOk(sale, waiting).path("paperOwner").path("state").asString());
		assertNotNull(party(party).get("discarded_at"));
		assertEquals(List.of(), recordsWith(phone), "the number is free");

		Passed worked = house(unique("Withdraw Worked"));
		acceptedEvidence(worked, NAME, recordPhone());
		readyToComplete(worked);
		String undecided = paperOwners().pairOpen(intakeId(worked.leadId()), intakeId(selectedHouse("Withdraw Pair").leadId()));
		assertNotNull(blockOk(sale, worked.leadId()).path("target").path("mode").asString(null));

		assertStopped(true, false, 0, homeWithdrawn(sale, worked.leadId()));

		JsonNode block = blockOk(sale, worked.leadId());
		assertEquals("DRAFT", block.path("status").asString());
		assertTrue(block.path("target").isNull(), block.toString());
		assertEquals(0, block.path("availability").size());
		assertEquals("CLOSED", jdbc.queryForObject("select status from inventory_duplicate_cases where id = ?", String.class, undecided));
		assertRefused(409, "OWNER_PROOF_REQUIRED", preview(sale, worked.leadId()));
	}

	/** Evidence of the result, accepted and not restored with, beside evidence that waits on a newer row. */
	@Test
	void property_evidenceOnBothRows_bothEnd() throws Exception {
		Passed first = house(unique("Withdraw Both Rows"));
		String phone = recordPhone();
		completedOnPaper(first, NAME, phone);
		homeWithdrawn(sale, first.leadId());
		recorded(first.leadId(), NAME, phone);
		acceptedRightNow(manager, first.leadId());
		Passed second = newSurvey(first, "Withdraw Both Rows Again");
		selected(second.leadId(), second.spaceIds());
		recorded(second.leadId(), NAME, phone);
		assertEquals(List.of(false, true, true), proofsOf(first.leadId()).stream().map(proof -> proof.get("withdrawn_at") == null
				&& proof.get("voided_at") == null).toList());

		assertStopped(true, false, 1, homeWithdrawn(sale, first.leadId()));

		Object at = withdrawalsOf(first.leadId()).getLast().get("recorded_at");
		assertEquals(List.of(at, at, at), proofsOf(first.leadId()).stream().map(proof -> proof.get("withdrawn_at")).toList());
		assertEquals(2, suspensionsInHistory(first.leadId()).size(), "the first withdrawal, and the end of the newer evidence");
	}

	/** An account's request that waits, was declined or was voided reads the same to staff until its end, so it answers the same. */
	@Test
	void property_declinedRequest_sameAnswer() throws Exception {
		List<List<Object>> open = new ArrayList<>();
		List<List<Object>> completed = new ArrayList<>();
		for (String fate : List.of("waiting", "declined", "voided")) {
			Passed onOpen = selectedHouse("Withdraw Request");
			open.add(withdrawnRequest(onOpen, fate, owner()));

			TestUser account = owner();
			Passed onResult = house(unique("Withdraw Request Result"));
			onAccountPath(() -> {
				createdHouse(onResult, account);
				String request = jdbc.queryForObject("select request_id from inventory_owner_proofs where lead_id = ?", String.class,
						onResult.leadId());
				assertEquals(204, withdraw(account, request, passwordOf(account)).status());
				return null;
			});
			completed.add(withdrawnRequest(onResult, fate, account));
		}

		assertEquals(1, Set.copyOf(open).size(), open.toString());
		assertEquals(1, Set.copyOf(completed).size(), completed.toString());
	}

	/** The answer, the block after it and the History, without what belongs to the lead alone. */
	private List<Object> withdrawnRequest(Passed passed, String fate, TestUser asked) throws Exception {
		Issued issued = onAccountPath(() -> issued(passed.leadId(), address(asked)));
		switch (fate) {
			case "declined" -> assertEquals(204, decline(asked, issued.requestId(), issued.code()).status());
			case "voided" -> jdbc.update("update inventory_owner_requests set voided_at = ?, display_snapshot = null where id = ?",
					Timestamp.from(Instant.now()), issued.requestId());
			default -> { }
		}
		Result answer = withdrawLandlord(sale, passed.leadId(), withdrawal(versionOf(sale, passed.leadId())));
		SurveyApiTestSupport.ok(answer);
		assertTrue(answer.body().path("workStopped").asBoolean(), fate);
		return List.of(comparable(answer, passed), withoutTimes(comparable(block(sale, passed.leadId()), passed).toString()),
				jdbc.queryForList("select type, actor_user_id, reference_no from owner_lead_activities where lead_id = ?"
						+ " and type like 'INVENTORY%' order by occurred_at, id", passed.leadId()));
	}

	@Test
	void property_answer_eachLine() throws Exception {
		String refused = waiting("Withdraw After Refusal");
		paperRefused(manager, refused, "OUT_OF_SCOPE");
		assertStopped(false, false, 0, homeWithdrawn(sale, refused));

		String waiting = waiting("Withdraw Twice");
		assertStopped(true, false, 0, homeWithdrawn(sale, waiting));
		assertStopped(false, false, 0, homeWithdrawn(sale, waiting));

		String completed = result("Withdraw Result").leadId();
		assertStopped(false, true, 1, homeWithdrawn(sale, completed));
		assertStopped(false, false, 1, homeWithdrawn(sale, completed));

		Passed behind = result("Withdraw Behind A New Row");
		Passed again = newSurvey(behind, "Withdraw New Row");
		selected(again.leadId(), again.spaceIds());
		assertStopped(false, true, 1, homeWithdrawn(sale, again.leadId()));
	}

	/** Newer evidence waits on a result that had stopped in each way: the work stops now, the result had stopped already. */
	@Test
	void property_answer_newerEvidenceOnAStoppedResult() throws Exception {
		for (String stop : List.of("withdrawn", "stopped", "voided")) {
			Passed passed = house(unique("Withdraw Newer Evidence"));
			String phone = recordPhone();
			completedOnPaper(passed, NAME, phone);
			Object named = intakeRow(passed.leadId()).get("proof_id");
			switch (stop) {
				case "withdrawn" -> paperOwners().withdraw((String) named, Instant.now());
				case "stopped" -> paperOwners().stopAll(partyOf(passed.leadId()));
				default -> voided((String) named);
			}
			recorded(passed.leadId(), NAME, phone);

			assertStopped(true, false, 1, homeWithdrawn(sale, passed.leadId()));

			assertEquals(1, suspensionsInHistory(passed.leadId()).size(), stop);
			assertNotNull(proofRow(named).get("withdrawn_at"), stop);
		}
	}

	// ==================== one home: when it is taken ====================

	@Test
	void property_staleVersion_409() throws Exception {
		String lead = waiting("Withdraw Stale");
		long version = versionOf(sale, lead);

		for (Long other : java.util.Arrays.asList(version - 1, version + 1, null)) {
			assertNothingStored(409, "CONCURRENT_MODIFICATION", lead, () -> withdrawLandlord(sale, lead, withdrawal(other)));
		}
		assertEquals(List.of(), withdrawalsOf(lead));

		String without = waiting("Withdraw Without A Row");
		closed(without);
		assertNothingStored(409, "CONCURRENT_MODIFICATION", without, () -> withdrawLandlord(manager, without, withdrawal(0L)));
	}

	/** A closed lead has no intake of now, so there is no version to name; the landlord's word is stored all the same. */
	@Test
	void property_closedLead_ok() throws Exception {
		String lead = waiting("Withdraw Closed");
		String proof = proofInForce(lead);
		closed(lead);
		assertNull(versionOf(manager, lead));

		assertStopped(false, false, 0, homeWithdrawn(manager, lead));

		assertNotNull(proofRow(proof).get("withdrawn_at"));
		assertEquals(intakeId(lead), withdrawalsOf(lead).getFirst().get("intake_id"));
	}

	/** The survey behind the intake was taken back: its evidence is stamped, and the next command settles the row. */
	@Test
	void property_deadRow_stampedNotSettled() throws Exception {
		Passed passed = selectedHouse("Withdraw Dead Row");
		recorded(passed.leadId(), NAME, recordPhone());
		String proof = proofInForce(passed.leadId());
		String row = intakeId(passed.leadId());
		fixture.requalify(leader, passed.checklistId(), "OTHER");

		assertStopped(false, false, 0, homeWithdrawn(sale, passed.leadId()));

		assertNotNull(proofRow(proof).get("withdrawn_at"));
		assertNull(proofRow(proof).get("voided_at"));
		assertEquals("DRAFT", intakeRow(passed.leadId()).get("status"));
		Passed again = fixture.revisit(leader, sale, passed.leadId(), "WHOLE", "HOUSE", unique("Withdraw Dead Row Again"), "A1");
		selected(again.leadId(), again.spaceIds());
		assertEquals("ABANDONED", jdbc.queryForObject("select status from inventory_intakes where id = ?", String.class, row));
	}

	@Test
	void withdrawal_afterRefusal_stored() throws Exception {
		String lead = waiting("Withdraw Refused");
		paperRefused(manager, lead, "OUT_OF_SCOPE");
		Map<String, Object> proof = proofsOf(lead).getFirst();
		Map<String, Object> row = intakeRow(lead);

		homeWithdrawn(leader, lead);

		Map<String, Object> stored = withdrawalsOf(lead).getFirst();
		assertEquals(leader.userId(), stored.get("recorded_by_user_id"));
		assertEquals(today().minusDays(1).toString(), stored.get("told_on").toString());
		assertEquals("PHONE_CALL", stored.get("channel"));
		assertEquals("LANDLORD", stored.get("informant"));
		assertEquals(proof, proofsOf(lead).getFirst(), "what is over stays as it ended");
		assertEquals(row, intakeRow(lead));
	}

	@Test
	void withdrawal_afterNewSelection_stored() throws Exception {
		Passed parts = fixture.parts(leader, sale, "WHOLE_BUILDING", unique("Withdraw New Selection"), "P101", "P102");
		selected(parts.leadId(), List.of(parts.spaceIds().getFirst()));
		recorded(parts.leadId(), NAME, recordPhone());
		selected(parts.leadId(), List.of(parts.spaceIds().getLast()));

		assertStopped(false, false, 0, homeWithdrawn(sale, parts.leadId()));

		assertEquals(1, withdrawalsOf(parts.leadId()).size());
	}

	@Test
	void withdrawal_repeated_movesStopTime() throws Exception {
		String lead = result("Withdraw Repeated").leadId();
		Object named = intakeRow(lead).get("proof_id");
		homeWithdrawn(sale, lead);
		Timestamp first = (Timestamp) proofRow(named).get("withdrawn_at");
		long version = versionOf(sale, lead);

		homeWithdrawn(sale, lead);

		Timestamp second = (Timestamp) proofRow(named).get("withdrawn_at");
		assertTrue(second.after(first));
		assertEquals(List.of(first, second), withdrawalsOf(lead).stream().map(row -> row.get("recorded_at")).toList());
		assertEquals(version + 1, versionOf(sale, lead));
	}

	@Test
	void withdrawal_neverHadEvidence_409() throws Exception {
		for (String lead : List.of(house(unique("Withdraw Nothing")).leadId(), selectedHouse("Withdraw Nothing").leadId())) {
			assertRefused(409, "NOTHING_TO_WITHDRAW", withdrawLandlord(sale, lead, withdrawal(versionOf(sale, lead))));
			assertRefused(409, "NOTHING_TO_WITHDRAW", withdrawLandlord(sale, lead, withdrawal(99L)));
			assertEquals(List.of(), withdrawalsOf(lead));
		}
	}

	@Test
	void withdrawal_oneHistoryEntry() throws Exception {
		String lead = result("Withdraw History").leadId();

		homeWithdrawn(manager, lead);
		homeWithdrawn(sale, lead);

		List<Map<String, Object>> entries = suspensionsInHistory(lead);
		assertEquals(1, entries.size());
		assertEquals(manager.userId(), entries.getFirst().get("actor_user_id"));
		assertEquals(intakeId(lead), entries.getFirst().get("reference_id"));
	}

	/**
	 * Staff record what an account that had confirmed the lead did already: the History gets it once, with their name. It is the
	 * History that a stop of everything leaves which another lead's check has ended, so it tells nobody of the account.
	 */
	@Test
	void withdrawal_afterAccountsStop_writesItsEntry() throws Exception {
		List<List<Map<String, Object>>> histories = new ArrayList<>();
		for (boolean byAccount : List.of(true, false)) {
			String phone = recordPhone();
			Passed passed = house(unique("Withdraw After An Account " + byAccount));
			TestUser account = owner();
			Issued issued = onAccountPath(() -> proved(passed, account));
			recorded(passed.leadId(), NAME, phone);
			accepted(manager, passed.leadId());
			readyToComplete(passed);
			completed(passed.leadId());
			String lead = passed.leadId();
			if (byAccount) {
				assertEquals(204, withdraw(account, issued.requestId(), passwordOf(account)).status());
			} else {
				Passed elsewhere = house(unique("Withdraw After An Account Elsewhere"));
				completedOnPaper(elsewhere, NAME, phone);
				everyHomeStopped(manager, elsewhere.leadId(), (String) intakeRow(elsewhere.leadId()).get("proof_id"));
				returned(elsewhere.leadId(), NAME, phone);
			}
			assertPaperState("PROPERTY_PAUSED", lead);
			assertEquals(List.of(), suspensionsInHistory(lead));

			assertStopped(false, false, 1, homeWithdrawn(manager, lead));

			assertPaperState("WITHDRAWN", lead);
			assertEquals(List.of(manager.userId()), suspensionsInHistory(lead).stream().map(entry -> entry.get("actor_user_id")).toList());
			homeWithdrawn(manager, lead);
			assertEquals(1, suspensionsInHistory(lead).size());
			assertEquals(0, notices(account, "OWNER_WITHDRAWAL_RECORDED"));
			histories.add(jdbc.queryForList("select type, actor_user_id, reference_no from owner_lead_activities where lead_id = ?"
					+ " order by occurred_at, id", lead));
		}
		assertEquals(histories.getFirst(), histories.getLast());
	}

	@Test
	void withdrawal_noLimit() throws Exception {
		String lead = waiting("Withdraw No Limit");

		for (int i = 0; i < 31; i++) {
			homeWithdrawn(sale, lead);
		}

		assertEquals(31, withdrawalsOf(lead).size());
	}

	/** Nobody who has to answer a question can keep a landlord's word from being stored. */
	@Test
	void withdrawal_staffPhonePortFails_stored() throws Exception {
		String completed = result("Withdraw Ports Fail").leadId();
		String waiting = waiting("Withdraw Ports Fail");
		Map<String, Object> ofResult = withdrawal(versionOf(sale, completed));
		Map<String, Object> ofWork = withdrawal(versionOf(sale, waiting));
		ports.allFail();

		SurveyApiTestSupport.ok(withdrawLandlord(sale, completed, ofResult));
		SurveyApiTestSupport.ok(withdrawLandlord(manager, waiting, ofWork));

		assertEquals(1, withdrawalsOf(completed).size());
		assertNotNull(proofRow(intakeRow(completed).get("proof_id")).get("withdrawn_at"));
		assertEquals("DRAFT", intakeRow(waiting).get("status"));
	}

	@Test
	void withdrawal_toldTomorrow_400() throws Exception {
		String lead = waiting("Withdraw Told Tomorrow");
		Map<String, Object> body = withdrawal(versionOf(sale, lead));

		for (String day : List.of(today().plusDays(1).toString(), "1899-12-31")) {
			assertNothingStored(400, "VALIDATION_FAILED", lead, () -> withdrawLandlord(sale, lead, with(body, "toldOn", day)), "toldOn");
		}
		assertEquals(List.of(), withdrawalsOf(lead));
		SurveyApiTestSupport.ok(withdrawLandlord(sale, lead, with(body, "toldOn", today().toString())));
	}

	// ==================== one home: an account's confirmation ====================

	/** The account hears that staff recorded it, confirms again, and the Sale restores the result. */
	@Test
	void accountResult_newNoticeKind() throws Exception {
		TestUser account = owner();
		Passed passed = accountResult("Withdraw Account Result", account);

		assertStopped(false, true, 1, homeWithdrawn(sale, passed.leadId()));

		assertEquals(1, notices(account, "OWNER_WITHDRAWAL_RECORDED"));
		assertEquals(0, notices(account, "OWNER_WITHDRAWN"));
		assertEquals(Set.of("OWNER_NOT_CONFIRMED"), readinessReasons(blockOk(sale, passed.leadId())));
		assertEquals(0, count("select count(*) from inventory_intake_events where intake_id = ? and action = 'OWNER_WITHDRAWN'",
				intakeId(passed.leadId())), "only an account's own withdrawal leaves this event");
		assertNull(jdbc.queryForObject("select display_snapshot from inventory_owner_requests where intake_id = ?", String.class,
				intakeId(passed.leadId())));

		Issued next = issued(passed.leadId(), address(account));
		confirmed(account, next);
		assertEquals(204, enter(account, next.requestId(), started(manager, passed.leadId())).status());
		SurveyApiTestSupport.ok(sendRestoration(passed.leadId()));
		assertEquals("USABLE", blockOk(sale, passed.leadId()).path("readiness").path("state").asString());
	}

	@Test
	void accountResult_repeated_oneNotice() throws Exception {
		TestUser account = owner();
		String lead = accountResult("Withdraw Account Twice", account).leadId();
		Map<String, Object> body = withdrawal(versionOf(manager, lead));
		SurveyApiTestSupport.ok(withdrawLandlord(manager, lead, body));

		assertRefused(409, "CONCURRENT_MODIFICATION", withdrawLandlord(manager, lead, body));
		homeWithdrawn(manager, lead);

		assertEquals(1, notices(account, "OWNER_WITHDRAWAL_RECORDED"));
		assertEquals(1, suspensionsInHistory(lead).size());
	}

	@Test
	void accountConfirmationBeforeCompletion_oneNotice() throws Exception {
		TestUser account = owner();
		Passed passed = house(unique("Withdraw Account Open"));
		onAccountPath(() -> checked(passed, account));

		assertStopped(true, false, 0, homeWithdrawn(sale, passed.leadId()));

		assertEquals(1, notices(account, "OWNER_WITHDRAWAL_RECORDED"));
		assertEquals("DRAFT", intakeRow(passed.leadId()).get("status"));
		assertEquals(List.of(), suspensionsInHistory(passed.leadId()));
	}

	/** Nobody confirmed anything, so nobody is told; the request that waited is over. */
	@Test
	void accountRequestOnly_noNotice() throws Exception {
		TestUser account = owner();
		Passed passed = selectedHouse("Withdraw Account Request");
		Issued issued = onAccountPath(() -> issued(passed.leadId(), address(account)));

		assertStopped(true, false, 0, homeWithdrawn(sale, passed.leadId()));

		assertEquals(0, notices(account, "OWNER_WITHDRAWAL_RECORDED"));
		assertRefused(400, "CONFIRMATION_INVALID", confirm(account, issued.requestId(), issued.code(), passwordOf(account), STATEMENT));
		assertEquals(1, withdrawalsOf(passed.leadId()).size());
	}

	@Test
	void paper_writesNoNotice() throws Exception {
		String completed = result("Withdraw Paper Notice").leadId();
		String waiting = waiting("Withdraw Paper Notice");
		int before = count("select count(*) from auth_email_notifications");

		homeWithdrawn(sale, completed);
		homeWithdrawn(sale, waiting);

		assertEquals(before, count("select count(*) from auth_email_notifications"));
	}

	// ==================== one home: what else it writes ====================

	@Test
	void property_oneInstantEverywhere() throws Exception {
		String lead = result("Withdraw One Instant").leadId();

		homeWithdrawn(sale, lead);

		Object at = withdrawalsOf(lead).getFirst().get("recorded_at");
		assertEquals(at, proofRow(intakeRow(lead).get("proof_id")).get("withdrawn_at"));
		assertEquals(at, intakeRow(lead).get("updated_at"));
		assertEquals(at, suspensionsInHistory(lead).getFirst().get("occurred_at"));
	}

	/** Whoever records a withdrawal took no part in the evidence (PL-10): the same manager checks the next one. */
	@Test
	void withdrawal_recorderMayCheckLater_ok() throws Exception {
		Passed passed = selectedHouse("Withdraw Recorder Checks");
		String phone = recordPhone();
		recorded(passed.leadId(), NAME, phone);
		String before = proofInForce(passed.leadId());
		homeWithdrawn(manager, passed.leadId());
		recorded(passed.leadId(), NAME, phone);
		assertNotEquals(before, proofInForce(passed.leadId()));

		Instant stop = ((Timestamp) withdrawalsOf(passed.leadId()).getFirst().get("recorded_at")).toInstant();
		Map<String, Object> met = with(meeting(checkContextOk(manager, passed.leadId())), "contactedAt", stop.plusMillis(1).toString());
		SurveyApiTestSupport.ok(accept(manager, passed.leadId(), met));

		assertEquals("CHECKED", blockOk(sale, passed.leadId()).path("paperOwner").path("state").asString());
	}

	// ==================== every home ====================

	/** Each lead's result reads these reasons, and so do the reads of its units. */
	private void assertReasons(List<String> expected, String... leads) throws Exception {
		for (String lead : leads) {
			assertEquals(Set.copyOf(expected), readinessReasons(blockOk(leader, lead)), lead);
		}
		new UnitIntakeParity(unitIntakes, readiness, jdbc).check(leads);
	}

	/** Two leads on one home, a third on another, and one whose evidence waits, all of one landlord. */
	private record Everywhere(TwoLeads home, String third, String waiting) {

		String[] results() {
			return new String[] {home.first().leadId(), home.second().leadId(), third};
		}
	}

	private Everywhere everywhere(String text) throws Exception {
		Instant called = Instant.now().minusSeconds(7200);
		TwoLeads home = twoLeadsOneHome(text, called);
		Passed third = house(unique(text + " Third"));
		onAccountPath(() -> createdHouse(third, owner()));
		paperOwners().paperResult(third.leadId(), home.party(), called);
		String waiting = selectedHouse(text + " Waiting").leadId();
		recorded(waiting, NAME, home.phone());
		return new Everywhere(home, third.leadId(), waiting);
	}

	private Everywhere stoppedEverywhere(String text) throws Exception {
		Everywhere all = everywhere(text);
		assertStopped(false, true, 2, everyHomeStopped(leader, all.home().first().leadId(), all.home().firstProof()));
		return all;
	}

	@Test
	void stopAll_everyLead() throws Exception {
		Everywhere all = everywhere("Stop Every Lead");
		TwoLeads home = all.home();
		String here = home.first().leadId();
		Map<String, Object> before = party(home.party());
		String rows = "select * from inventory_intakes where lead_id in (?, ?, ?, ?) order by id";
		String evidence = "select * from inventory_owner_proofs where lead_id in (?, ?, ?, ?) order by id";
		Object[] leads = {here, home.second().leadId(), all.third(), all.waiting()};
		List<Map<String, Object>> rowsBefore = jdbc.queryForList(rows, leads);
		List<Map<String, Object>> evidenceBefore = jdbc.queryForList(evidence, leads);

		assertStopped(false, true, 2, everyHomeStopped(leader, here, home.firstProof()));

		assertReasons(STOPPED, all.results());
		for (String lead : all.results()) {
			assertPaperState("STOPPED", lead);
			assertEquals(lead.equals(here) ? 1 : 0, suspensionsInHistory(lead).size(), lead);
		}
		assertPaperState("CHECK_REQUIRED", all.waiting());
		assertEquals(leader.userId(), suspensionsInHistory(here).getFirst().get("actor_user_id"));
		assertEquals(rowsBefore, jdbc.queryForList(rows, leads), "no lead's intake is written");
		assertEquals(evidenceBefore, jdbc.queryForList(evidence, leads), "the counter alone ends the evidence");
		assertEquals(List.of(), withdrawalsOf(here));
		Map<String, Object> after = party(home.party());
		assertEquals("STOPPED", after.get("state"));
		assertEquals(1, after.get("stops"));
		assertEquals((Long) before.get("version") + 1, after.get("version"));
		assertEquals(before.get("checked_at"), after.get("checked_at"));
		Map<String, Object> entry = jdbc.queryForMap("select * from landlord_party_history where party_id = ? and type = 'STOPPED'",
				home.party());
		assertEquals(here, entry.get("lead_id"));
		assertEquals(leader.userId(), entry.get("actor_user_id"));
		assertEquals(today().minusDays(1).toString(), entry.get("told_on").toString());
		assertEquals("PHONE_CALL", entry.get("channel"));
		assertEquals("LANDLORD", entry.get("informant"));
		assertEquals(after.get("updated_at"), entry.get("occurred_at"));
	}

	/** Evidence that was recorded after the first stop is as dead as the rest after the second one. */
	@Test
	void stopAll_twice() throws Exception {
		Passed passed = house(unique("Stop Twice"));
		String phone = recordPhone();
		completedOnPaper(passed, NAME, phone);
		String lead = passed.leadId();
		String named = (String) intakeRow(lead).get("proof_id");
		String party = partyOf(lead);
		assertStopped(false, true, 1, everyHomeStopped(leader, lead, named));
		recorded(lead, NAME, phone);
		String between = proofInForce(lead);
		assertNotEquals(named, between);

		assertStopped(true, false, 1, everyHomeStopped(leader, lead, named));

		assertEquals(2, party(party).get("stops"));
		assertEquals(1, suspensionsInHistory(lead).size());
		Map<String, Object> met = with(meeting(between, (Long) party(party).get("version"), versionOf(manager, lead)), "contactedAt",
				Instant.now().toString());
		assertNothingStored(409, "INTAKE_STATE", lead, () -> accept(manager, lead, met));
		returned(lead, NAME, phone);
		assertReasons(List.of(), lead);
	}

	@Test
	void stopAll_firstAcceptRevivesOne() throws Exception {
		Everywhere all = stoppedEverywhere("Stop First Accept");
		String here = all.home().first().leadId();

		returned(here, NAME, all.home().phone());

		assertEquals("ACTIVE", party(all.home().party()).get("state"));
		assertPaperState("CHECKED", here);
		assertEquals(Set.of(), readinessReasons(blockOk(leader, here)));
		for (String other : List.of(all.home().second().leadId(), all.third())) {
			assertPaperState("PROPERTY_PAUSED", other);
			assertEquals(Set.of("OWNER_NOT_CONFIRMED"), readinessReasons(blockOk(leader, other)), other);
		}
		new UnitIntakeParity(unitIntakes, readiness, jdbc).check(all.results());
	}

	@Test
	void stopAll_firstAcceptRevivesOne_forUnitsMatches() throws Exception {
		Everywhere all = stoppedEverywhere("Stop First Accept Set");
		returned(all.home().first().leadId(), NAME, all.home().phone());

		new UnitIntakeParity(unitIntakes, readiness, jdbc).check(all.results());
	}

	/** The check on one lead of the home says nothing about the evidence of the other (PL-20). */
	@Test
	void stopAll_twoLeadsOneHome_eachChecked() throws Exception {
		TwoLeads home = stoppedEverywhere("Stop Each Checked").home();
		String second = home.second().leadId();
		returned(home.first().leadId(), NAME, home.phone());

		assertRefused(409, "OWNER_PROOF_REQUIRED", sendRestoration(second));
		assertEquals(Set.of("OWNER_NOT_CONFIRMED"), readinessReasons(blockOk(leader, second)));
		returned(second, NAME, home.phone());

		assertReasons(List.of(), home.first().leadId(), second);
	}

	/** The lead goes on by evidence of its own; what was accepted and not completed yet is work, not a result. */
	@Test
	void stopAll_openIntake_answersWork() throws Exception {
		Passed passed = house(unique("Stop Open Intake"));
		String phone = recordPhone();
		acceptedEvidence(passed, NAME, phone);
		String lead = passed.leadId();
		String proof = proofInForce(lead);

		assertStopped(true, false, 0, everyHomeStopped(manager, lead, proof));

		assertPaperState("STOPPED", lead);
		assertStepsRefused("OWNER_PROOF_REQUIRED", passed);
		assertEquals(List.of(), suspensionsInHistory(lead));
		recorded(lead, NAME, phone);
		acceptedRightNow(manager, lead);
		readyToComplete(passed);
		completed(lead);
		assertReasons(List.of(), lead);
	}

	@Test
	void stopAll_sale_403() throws Exception {
		String lead = result("Stop By A Sale").leadId();
		Map<String, Object> body = landlordStop((String) intakeRow(lead).get("proof_id"), versionOf(sale, lead));

		assertNothingStored(403, "OWNER_CHECK_NOT_ALLOWED", lead, () -> withdrawLandlord(sale, lead, body));
		assertNothingStored(404, "NOT_FOUND", lead, () -> withdrawLandlord(otherSale, lead, body));
	}

	/** As the assignee they read no name and no phone, and as a manager they stop everything (spec 5.1). */
	@Test
	void stopAll_leaderWhoIsAssignee_ok() throws Exception {
		String lead = result("Stop By Its Leader").leadId();
		fixture.checklists().reassign(manager, lead, leader);

		assertStopped(false, true, 1, everyHomeStopped(leader, lead, (String) intakeRow(lead).get("proof_id")));
	}

	/** Whoever confirms a stop has read how many homes it takes, and which record it is about. */
	@Test
	void stopAll_countDiffers_409() throws Exception {
		String lead = result("Stop Count").leadId();
		Map<String, Object> body = landlordStop((String) intakeRow(lead).get("proof_id"), versionOf(leader, lead));

		for (int other : List.of(0, 2)) {
			assertNothingStored(409, "AFFECTED_PROPERTIES_CHANGED", lead,
					() -> withdrawLandlord(leader, lead, with(body, "affectedProperties", other)));
		}
		for (String version : List.of("landlordVersion", "expectedVersion")) {
			for (int step : List.of(-1, 1)) {
				assertNothingStored(409, "CONCURRENT_MODIFICATION", lead,
						() -> withdrawLandlord(leader, lead, with(body, version, (Long) body.get(version) + step)));
			}
		}
		SurveyApiTestSupport.ok(withdrawLandlord(leader, lead, body));
	}

	@Test
	void stopAll_unacceptedProof_404() throws Exception {
		String waiting = waiting("Stop Waiting");
		assertProofNotFound(waiting, proofInForce(waiting));

		String refused = waiting("Stop Refused");
		String ofRefused = proofInForce(refused);
		paperRefused(manager, refused, "OUT_OF_SCOPE");
		assertProofNotFound(refused, ofRefused);

		String cancelled = waiting("Stop Cancelled");
		accepted(manager, cancelled);
		String ofCancelled = proofInForce(cancelled);
		paperCancelled(manager, cancelled);
		assertProofNotFound(cancelled, ofCancelled);
	}

	@Test
	void stopAll_foreignProof_404() throws Exception {
		String elsewhere = (String) intakeRow(result("Stop Elsewhere").leadId()).get("proof_id");
		String lead = result("Stop Foreign").leadId();
		assertProofNotFound(lead, elsewhere);
		Map<String, Object> unknown = with(landlordStop(elsewhere, versionOf(leader, lead)), "proofId", UNKNOWN_ID);
		assertNothingStored(404, "NOT_FOUND", lead, () -> withdrawLandlord(leader, lead, unknown));

		TestUser account = owner();
		String ofAccount = accountResult("Stop Account Proof", account).leadId();
		Map<String, Object> body = landlordStop(elsewhere, versionOf(leader, ofAccount));
		assertRefused(404, "NOT_FOUND", withdrawLandlord(leader, ofAccount, with(body, "proofId", intakeRow(ofAccount).get("proof_id"))));
	}

	private void assertProofNotFound(String leadId, String proofId) throws Exception {
		Map<String, Object> body = landlordStop(proofId, versionOf(leader, leadId));
		assertNothingStored(404, "NOT_FOUND", leadId, () -> withdrawLandlord(leader, leadId, body));
	}

	@Test
	void stopAll_twoLeadsOneHome_countsOnce() throws Exception {
		TwoLeads home = twoLeadsOneHome("Stop Counts Once", Instant.now().minusSeconds(7200));
		String lead = home.second().leadId();
		Map<String, Object> body = landlordStop(home.secondProof(), versionOf(leader, lead));

		Result answer = withdrawLandlord(leader, lead, with(body, "affectedProperties", 1));

		SurveyApiTestSupport.ok(answer);
		assertStopped(false, true, 1, answer.body());
	}

	// ==================== what is read before ====================

	private static List<String> scopes(JsonNode read) {
		List<String> scopes = new ArrayList<>();
		read.path("scopes").forEach(scope -> scopes.add(scope.asString()));
		return scopes;
	}

	/** Nobody learns from the scopes that accepted evidence stands, but a manager, who may read the record anyway. */
	@Test
	void withdrawals_scopesByRole() throws Exception {
		String waiting = waiting("Read Scopes Waiting");
		String accepted = result("Read Scopes").leadId();
		String proof = (String) intakeRow(accepted).get("proof_id");

		for (String lead : List.of(waiting, accepted)) {
			JsonNode ofSale = withdrawalsOk(sale, lead);
			assertEquals(List.of("PROPERTY"), scopes(ofSale));
			assertTrue(ofSale.path("landlord").isNull(), ofSale.toString());
			assertEquals(versionOf(sale, lead), ofSale.path("version").asLong());
		}
		for (TestUser caller : List.of(leader, manager, admin)) {
			JsonNode before = withdrawalsOk(caller, waiting);
			assertEquals(List.of("PROPERTY"), scopes(before));
			assertTrue(before.path("landlord").isNull(), before.toString());

			JsonNode read = withdrawalsOk(caller, accepted);
			assertEquals(List.of("PROPERTY", "LANDLORD"), scopes(read));
			assertEquals(proof, read.path("landlord").path("proofId").asString());
			assertEquals(((Number) party(partyOf(accepted)).get("version")).longValue(),
					read.path("landlord").path("landlordVersion").asLong());
			assertEquals(1, read.path("landlord").path("affectedProperties").asInt());
		}
		assertRefused(404, "NOT_FOUND", withdrawals(otherSale, accepted));
		assertRefused(404, "NOT_FOUND", withdrawals(leader, UNKNOWN_ID));
		assertRefused(409, "NOTHING_TO_WITHDRAW", withdrawals(sale, selectedHouse("Read Nothing").leadId()));
	}

	/** What was read is what the command asks for, also for a leader who works the lead. */
	@Test
	void withdrawals_leaderWhoIsAssignee_stopsWithWhatWasRead() throws Exception {
		String lead = result("Read By Its Leader").leadId();
		fixture.checklists().reassign(manager, lead, leader);

		JsonNode read = withdrawalsOk(leader, lead);
		assertEquals(0, read.path("withdrawals").path("total").asInt(-1));
		Map<String, Object> body = withdrawal(read.path("version").asLong());
		body.put("scope", "LANDLORD");
		body.put("proofId", read.path("landlord").path("proofId").asString());
		body.put("landlordVersion", read.path("landlord").path("landlordVersion").asLong());
		body.put("affectedProperties", read.path("landlord").path("affectedProperties").asInt());

		SurveyApiTestSupport.ok(withdrawLandlord(leader, lead, body));
	}

	/** A closed lead whose row is open has no current intake, so there is no version to send back. */
	@Test
	void withdrawals_noCurrentIntake_versionNull() throws Exception {
		String lead = waiting("Read Closed");
		closed(lead);

		JsonNode read = withdrawalsOk(leader, lead);

		assertTrue(read.path("version").isNull(), read.toString());
		SurveyApiTestSupport.ok(withdrawLandlord(leader, lead, withdrawal(null)));
	}

	@Test
	void withdrawals_listOnlyForManagers() throws Exception {
		String lead = waiting("Read List");
		homeWithdrawn(sale, lead);
		Map<String, Object> second = withdrawal(versionOf(leader, lead));
		second.put("channel", "OTHER");
		second.put("informant", "OTHER_PERSON");
		SurveyApiTestSupport.ok(withdrawLandlord(leader, lead, second));

		assertTrue(withdrawalsOk(sale, lead).path("withdrawals").isNull());

		JsonNode list = withdrawalsOk(manager, lead).path("withdrawals");
		assertEquals(2, list.path("total").asInt());
		assertEquals(List.of("OTHER/OTHER_PERSON/Intake Leader", "PHONE_CALL/LANDLORD/Intake Sale"), entries(list));
		JsonNode latest = list.path("newest").path(0);
		assertEquals(second.get("toldOn"), latest.path("toldOn").asString());
		assertEquals(((Timestamp) withdrawalsOf(lead).getLast().get("recorded_at")).toInstant(),
				Instant.parse(latest.path("recordedAt").asString()));
	}

	private static List<String> entries(JsonNode list) {
		List<String> entries = new ArrayList<>();
		list.path("newest").forEach(entry -> entries.add(entry.path("channel").asString() + "/" + entry.path("informant").asString()
				+ "/" + entry.path("recordedByName").asString(null)));
		return entries;
	}

	@Test
	void withdrawals_newestFifty() throws Exception {
		String lead = waiting("Read Fifty");
		Instant first = Instant.now().minusSeconds(3600).truncatedTo(ChronoUnit.MILLIS);
		for (int minute = 0; minute < 52; minute++) {
			paperOwners().withdrawalRecorded(intakeId(lead), first.plusSeconds(minute * 60L));
		}

		JsonNode list = withdrawalsOk(leader, lead).path("withdrawals");

		assertEquals(52, list.path("total").asInt());
		List<Instant> times = new ArrayList<>();
		list.path("newest").forEach(entry -> times.add(Instant.parse(entry.path("recordedAt").asString())));
		assertEquals(50, times.size());
		assertEquals(first.plusSeconds(51 * 60L), times.getFirst());
		assertEquals(first.plusSeconds(2 * 60L), times.getLast());
	}

	/** An account that is gone leaves what was recorded readable. */
	@Test
	void withdrawals_unknownActor_nameNull() throws Exception {
		String lead = waiting("Read Unknown Actor");
		homeWithdrawn(sale, lead);
		homeWithdrawn(sale, lead);
		jdbc.update("update inventory_owner_withdrawals set recorded_by_user_id = ? where id = ?", UNKNOWN_ID,
				withdrawalsOf(lead).getLast().get("id"));

		JsonNode list = withdrawalsOk(manager, lead).path("withdrawals");

		assertEquals(List.of("PHONE_CALL/LANDLORD/null", "PHONE_CALL/LANDLORD/Intake Sale"), entries(list));
		assertTrue(list.path("newest").path(0).path("recordedByName").isNull(), list.toString());
	}

	/** So it is read without a row in the access log, and while the intake is off. */
	@Test
	void withdrawals_namesNoLandlord() throws Exception {
		String phone = recordPhone();
		Passed passed = house(unique("Read No Name"));
		completedOnPaper(passed, NAME, phone);
		String record = partyOf(passed.leadId());
		homeWithdrawn(sale, passed.leadId());
		int logged = count("select count(*) from inventory_access_logs where lead_id = ?", passed.leadId());

		for (TestUser caller : List.of(sale, leader, manager)) {
			Result answer = withdrawals(caller, passed.leadId());
			SurveyApiTestSupport.ok(answer);
			for (String value : List.of(NAME, phone, "0" + phone.substring(3), record)) {
				assertEquals(-1, answer.rawBody().indexOf(value), answer.rawBody());
			}
			assertTrue(answer.header("Cache-Control").contains("no-store"), answer.header("Cache-Control"));
		}
		assertEquals(Set.of("scopes", "version", "landlord", "withdrawals"),
				Set.copyOf(withdrawalsOk(manager, passed.leadId()).propertyNames()));
		assertEquals(logged, count("select count(*) from inventory_access_logs where lead_id = ?", passed.leadId()));
	}

	@Test
	void withdrawals_proofOfAnotherLead_404() throws Exception {
		String elsewhere = (String) intakeRow(result("Read Elsewhere").leadId()).get("proof_id");
		String lead = result("Read Foreign").leadId();
		String own = (String) intakeRow(lead).get("proof_id");

		for (String proof : List.of(elsewhere, UNKNOWN_ID, "%00", "", "x".repeat(27))) {
			assertRefused(404, "NOT_FOUND", withdrawals(leader, lead, proof));
		}
		assertEquals(own, withdrawals(leader, lead, own).body().path("landlord").path("proofId").asString());
		SurveyApiTestSupport.ok(withdrawals(sale, lead, elsewhere));

		String waits = waiting("Read Waiting Proof");
		assertRefused(404, "NOT_FOUND", withdrawals(leader, waits, proofInForce(waits)));
	}

	/** An acceptance that was cancelled names nobody any more. */
	@Test
	void withdrawals_cancelledAcceptance_noLandlord() throws Exception {
		String lead = waiting("Read Cancelled");
		String proof = proofInForce(lead);
		accepted(manager, lead);
		assertEquals(0, withdrawalsOk(leader, lead).path("landlord").path("affectedProperties").asInt(-1), "accepted, no home yet");
		paperCancelled(manager, lead);

		assertEquals(List.of("PROPERTY"), scopes(withdrawalsOk(leader, lead)));
		assertRefused(404, "NOT_FOUND", withdrawals(leader, lead, proof));
	}
}
