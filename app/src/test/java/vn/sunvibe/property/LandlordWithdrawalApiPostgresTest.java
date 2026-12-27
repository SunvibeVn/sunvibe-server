package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * Staff record that a landlord withdraws one home, or stops all of them (property-create paper-owner spec 4.7; US-9, BR-30),
 * with the switch on. Needs Docker.
 */
class LandlordWithdrawalApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Dừng";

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
			open.add(withdrawnRequest(onOpen, fate));

			TestUser account = owner();
			Passed onResult = house(unique("Withdraw Request Result"));
			onAccountPath(() -> {
				createdHouse(onResult, account);
				String request = jdbc.queryForObject("select request_id from inventory_owner_proofs where lead_id = ?", String.class,
						onResult.leadId());
				assertEquals(204, withdraw(account, request, passwordOf(account)).status());
				return null;
			});
			completed.add(withdrawnRequest(onResult, fate));
		}

		assertEquals(1, Set.copyOf(open).size(), open.toString());
		assertEquals(1, Set.copyOf(completed).size(), completed.toString());
	}

	/** The answer, the block after it and the History, without what belongs to the lead alone. */
	private List<Object> withdrawnRequest(Passed passed, String fate) throws Exception {
		TestUser asked = owner();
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

	private static String withoutTimes(String text) {
		return text.replaceAll("\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z", "TIME").replaceAll("\"propertyCode\":\"[^\"]+\"", "\"propertyCode\":CODE");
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

		homeWithdrawn(sale, passed.leadId());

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
}
