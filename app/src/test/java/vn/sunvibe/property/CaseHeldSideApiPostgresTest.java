package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.application.usecase.intake.LandlordPartyCleanupUseCase;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * The landlord who waited behind a ruling, on paper, once the first one is gone (property-create paper-owner spec 4.10, 5.2,
 * PL-47): only evidence that somebody independent of both sides accepted after the ruling lets the intake go on. With the
 * switch on. Needs Docker.
 */
class CaseHeldSideApiPostgresTest extends CaseAnswerApiTestBase {

	private static final String NAME = "Trần Thị Bên Chờ";

	@Autowired
	private LandlordPartyCleanupUseCase cleanUp;

	@Override
	String phonePrefix() {
		return "0377";
	}

	// ==================== the two sides ====================

	/** A manager rules just now that both are one home, and that the winner goes on; both were accepted hours before. */
	private Pair held(String text) throws Exception {
		Pair pair = pair(text);
		paperOwners().ruledSame(pair.caseId(), intakeId(pair.winner().leadId()));
		return pair;
	}

	/** The same behind a winner of two parts that has selected the first of them. */
	private Pair heldBehindPart(String text) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed winner = fixture.parts(leader, sale, "WHOLE_BUILDING", unique(text + " Winner"), "P101", "P102");
		selected(winner.leadId(), winner.spaceIds().subList(0, 1));
		String record = paper.record(recordPhone());
		String proof = paper.accepted(intakeId(winner.leadId()), record, Instant.now().minusSeconds(14_400));
		Passed waiting = waiting(text, paper.record(recordPhone()), 7200);
		return new Pair(waiting, winner, proofInForce(waiting.leadId()), proof, record,
				paper.pairDecided(intakeId(waiting.leadId()), intakeId(winner.leadId())));
	}

	private void winnerGone(Pair pair) {
		paperOwners().withdraw(pair.winnerProof(), Instant.now());
	}

	/** The assignee records the landlord of the intake once more, with the phone of their record. */
	private Result recordAgain(String leadId) throws Exception {
		return record(leadId, NAME, (String) party(partyOf(leadId)).get("phone"));
	}

	/** Evidence of the side that waits has to be checked, though the first one is still there. */
	private JsonNode waitsForCheck(String leadId) throws Exception {
		corrected(admin, leadId);
		return checkContextOk(manager, leadId);
	}

	private static Map<String, Object> meetingNow(JsonNode context) {
		return with(meeting(context), "contactedAt", Instant.now().toString());
	}

	/** A manager whose only part is that they worked on this lead. */
	private TestUser workerOf(String fullName, Passed passed) throws Exception {
		TestUser worker = staff(fullName, "SALES_MANAGER");
		workedOn(passed.leadId(), worker);
		return worker;
	}

	// ==================== what is read ====================

	private void assertTakesEvidence(boolean expected, String leadId) throws Exception {
		JsonNode block = blockOk(sale, leadId);
		assertEquals(expected, block.path("takesEvidence").asBoolean(!expected), block.toString());
	}

	/** The intake waits wherever somebody asks, the state of its evidence stays, and its assignee may record again. */
	private void assertHeldAlone(String way, Passed waiting, Home anyHome) throws Exception {
		JsonNode block = blockOk(sale, waiting.leadId());
		assertEquals(List.of("CASE_OPEN", "WAITING", "CHECKED", true), List.of(block.path("status").asString(),
				block.path("caseState").asString(), block.path("paperOwner").path("state").asString(),
				block.path("takesEvidence").asBoolean()), way);
		assertStepsRefused("INTAKE_STATE", waiting);
		assertRefused(409, "INTAKE_STATE", link(waiting, anyHome.propertyId()));
	}

	private void assertGoesOn(Passed waiting) throws Exception {
		JsonNode block = blockOk(sale, waiting.leadId());
		assertEquals(List.of("OWNER_CONFIRMED", "DECIDED"),
				List.of(block.path("status").asString(), block.path("caseState").asString()), block.toString());
		readyToComplete(waiting);
		completed(waiting.leadId());
	}

	/** Whoever has a part in the other side neither reads about this evidence nor decides on it. */
	private void assertShutOut(TestUser caller, String leadId, JsonNode context) throws Exception {
		Map<String, Callable<Result>> paths = new LinkedHashMap<>();
		paths.put("context", () -> checkContext(caller, leadId));
		paths.put("acceptance", () -> accept(caller, leadId, meetingNow(context)));
		paths.put("refusal", () -> refusePaper(caller, leadId, refusal(context, "OTHER")));
		for (Callable<Result> path : paths.values()) {
			assertNothingStored(403, "CASE_NOT_ALLOWED", leadId, path);
		}
	}

	private void assertCannotCancel(TestUser caller, String leadId) throws Exception {
		assertNothingStored(403, "CASE_NOT_ALLOWED", leadId,
				() -> cancelPaper(caller, leadId, cancellation(checkContextOk(manager, leadId))));
	}

	// ==================== the first one goes ====================

	/** One way in which the first side goes. */
	private interface Exit {
		void of(Pair pair) throws Exception;
	}

	private Map<String, Exit> exits() {
		Map<String, Exit> exits = new LinkedHashMap<>();
		exits.put("Withdrawn", pair -> homeWithdrawn(sale, pair.winner().leadId()));
		exits.put("Stopped", pair -> everyHomeStopped(leader, pair.winner().leadId(), pair.winnerProof()));
		exits.put("Refused", pair -> {
			corrected(admin, pair.winner().leadId());
			assertWaits(pair.waiting().leadId());
			paperRefused(manager, pair.winner().leadId(), "OTHER");
		});
		exits.put("Cancelled", pair -> paperCancelled(manager, pair.winner().leadId()));
		exits.put("Selects Again", pair -> selected(pair.winner().leadId(), pair.winner().spaceIds().subList(1, 2)));
		exits.put("Closed", pair -> closed(pair.winner().leadId()));
		exits.put("Answered", pair -> ruledSame(openCase(pair.winner().leadId(), home("Held Answered Home")), SAME));
		return exits;
	}

	@Test
	void heldSide_winnerGone_waitsForIndependentCheck() throws Exception {
		Home anyHome = home("Held Any Home");
		for (Map.Entry<String, Exit> exit : exits().entrySet()) {
			String text = "Held " + exit.getKey();
			Pair pair = exit.getKey().equals("Selects Again") ? heldBehindPart(text) : held(text);
			assertWaits(pair.waiting().leadId());
			assertTakesEvidence(false, pair.waiting().leadId());

			exit.getValue().of(pair);

			assertHeldAlone(exit.getKey(), pair.waiting(), anyHome);
		}
	}

	/** What frees it is an acceptance after the ruling, whether the first one was gone by then or not. */
	@Test
	void heldSide_checkedAgain_completes() throws Exception {
		Pair goneFirst = held("Held Gone First");
		winnerGone(goneFirst);
		assertWaits(goneFirst.waiting().leadId());
		SurveyApiTestSupport.ok(recordAgain(goneFirst.waiting().leadId()));
		accepted(manager, goneFirst.waiting().leadId());
		assertGoesOn(goneFirst.waiting());

		Pair checkedFirst = held("Held Checked First");
		waitsForCheck(checkedFirst.waiting().leadId());
		acceptedRightNow(manager, checkedFirst.waiting().leadId());
		assertWaits(checkedFirst.waiting().leadId());
		winnerGone(checkedFirst);
		assertGoesOn(checkedFirst.waiting());
	}

	@Test
	void heldSide_recordsAgain_ok() throws Exception {
		Pair pair = held("Held Records Again");
		String lead = pair.waiting().leadId();
		assertRefused(409, "LANDLORD_ALREADY_CHECKED", recordAgain(lead));

		winnerGone(pair);

		SurveyApiTestSupport.ok(recordAgain(lead));
		assertPaperState("CHECK_REQUIRED", lead);
		assertEquals("AWAITING_OWNER", blockOk(sale, lead).path("status").asString());
		assertEquals(pair.waitingProof(), jdbc.queryForObject("select id from inventory_owner_proofs where intake_id = ? and"
				+ " voided_at is not null", String.class, intakeId(lead)));
	}

	/** Whatever the first side was: a landlord on paper has to be checked again behind an account too. */
	@Test
	void heldSide_paperBehindAccount_waits() throws Exception {
		Passed winner = ofAccount("Held Account Winner", owner(), true);
		Passed waiting = waiting("Held Behind Account", paperOwners().record(recordPhone()), 7200);
		paperOwners().pairDecided(intakeId(waiting.leadId()), intakeId(winner.leadId()));
		TestUser worker = workerOf("Held Account Worker", winner);
		assertWaits(waiting.leadId());

		paperOwners().withdraw(proofInForce(winner.leadId()), Instant.now());

		assertHeldAlone("behind an account", waiting, home("Held Beside Account"));
		SurveyApiTestSupport.ok(recordAgain(waiting.leadId()));
		assertShutOut(worker, waiting.leadId(), checkContextOk(manager, waiting.leadId()));
		accepted(manager, waiting.leadId());
		assertGoesOn(waiting);
	}

	// ==================== who checks ====================

	/** From the ruling on, whether the first one is there or gone; the log has one row for each of them in the hour. */
	@Test
	void heldSide_checkerOfOneSide_403_logged() throws Exception {
		Pair pair = held("Held One Side");
		String lead = pair.waiting().leadId();
		TestUser worker = workerOf("Held Winner Worker", pair.winner());
		TestUser recorder = staff("Held Winner Recorder", "SALES_MANAGER");
		recordedBy(pair.winnerProof(), recorder);
		TestUser ofThisSide = workerOf("Held Waiting Worker", pair.waiting());
		assertCannotCancel(worker, lead);
		JsonNode context = waitsForCheck(lead);

		for (TestUser caller : List.of(worker, recorder)) {
			assertShutOut(caller, lead, context);
		}
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", checkContext(ofThisSide, lead));
		winnerGone(pair);
		for (TestUser caller : List.of(worker, recorder)) {
			assertShutOut(caller, lead, context);
			assertEquals(1, count("select count(*) from inventory_access_logs where lead_id = ? and user_id = ? and action = ?", lead,
					caller.userId(), DENIED));
		}

		SurveyApiTestSupport.ok(accept(manager, lead, meetingNow(context)));
		assertGoesOn(pair.waiting());
	}

	/** A survey that has no answer is one whose visitors nobody knows, so nobody is known to be independent of that side. */
	@Test
	void heldSide_firstSideNotKnown_nobodyChecks() throws Exception {
		Pair pair = held("Held Not Known");
		String lead = pair.waiting().leadId();
		JsonNode context = waitsForCheck(lead);

		assertEquals(1, jdbc.update("update inventory_intakes set source_checklist_id = ? where id = ?", "0".repeat(26),
				intakeId(pair.winner().leadId())));

		assertShutOut(manager, lead, context);
	}

	/** It goes by the lead that waits, and only while the first one has no result: elsewhere a check is asked as before. */
	@Test
	void heldSide_firstSideOrCompletedOne_checkerAsBefore() throws Exception {
		Pair pair = held("Held As Before");
		TestUser ofTheWaiting = workerOf("Held Waiting Part", pair.waiting());
		TestUser ofTheWinner = workerOf("Held Winner Part", pair.winner());

		corrected(admin, pair.winner().leadId());
		acceptedRightNow(ofTheWaiting, pair.winner().leadId());

		waitsForCheck(pair.waiting().leadId());
		assertRefused(403, "CASE_NOT_ALLOWED", checkContext(ofTheWinner, pair.waiting().leadId()));
		readyToComplete(pair.winner());
		completed(pair.winner().leadId());
		acceptedRightNow(ofTheWinner, pair.waiting().leadId());
	}

	/** The pair names an intake of this lead, whatever the lead selected or had surveyed since. */
	@Test
	void heldSide_newSelectionOrSurvey_stillBothSides() throws Exception {
		Passed parts = fixture.parts(leader, sale, "WHOLE_BUILDING", unique("Held Selection"), "P101", "P102");
		selected(parts.leadId(), parts.spaceIds().subList(0, 1));
		TestUser ofFirst = behindAnother(parts, "Held Selection Winner");
		selected(parts.leadId(), parts.spaceIds().subList(1, 2));
		assertStillBothSides(ofFirst, parts.leadId());

		Passed surveyed = selectedHouse("Held Survey");
		TestUser ofSecond = behindAnother(surveyed, "Held Survey Winner");
		Passed again = newSurvey(surveyed, "Held Survey Again");
		selected(again.leadId(), again.spaceIds());
		assertStillBothSides(ofSecond, again.leadId());
	}

	/** This intake has accepted evidence and waits behind another one. Answers a manager who worked on that other lead. */
	private TestUser behindAnother(Passed waiting, String text) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		paper.accepted(intakeId(waiting.leadId()), paper.record(recordPhone()), Instant.now().minusSeconds(7200));
		Passed winner = waiting(text, paper.record(recordPhone()), 14_400);
		paper.pairDecided(intakeId(waiting.leadId()), intakeId(winner.leadId()));
		return workerOf(text + " Worker", winner);
	}

	/** They may still say what the paper says after all (BR-29), but they check it neither before nor after. */
	private void assertStillBothSides(TestUser ofOtherSide, String leadId) throws Exception {
		assertEquals("NONE", blockOk(sale, leadId).path("caseState").asString());
		recorded(leadId, NAME, recordPhone());
		assertShutOut(ofOtherSide, leadId, checkContextOk(manager, leadId));
		accepted(manager, leadId);
		assertCannotCancel(ofOtherSide, leadId);

		corrected(ofOtherSide, leadId);

		assertEquals("AWAITING_OWNER", blockOk(sale, leadId).path("status").asString());
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", accept(ofOtherSide, leadId, meetingNow(checkContextOk(manager, leadId))));
		acceptedRightNow(manager, leadId);
		assertEquals("OWNER_CONFIRMED", blockOk(sale, leadId).path("status").asString());
	}

	/** A record that nobody has checked, with nobody of the test as its maker or typist but the Sale. */
	private String unchecked() {
		String record = paperOwners().record(recordPhone());
		assertEquals(1, jdbc.update("update landlord_parties set checked_at = null where id = ?", record));
		return record;
	}

	private void phoneTypedBy(String record, TestUser user) {
		assertEquals(1, jdbc.update("update landlord_parties set phone_by_user_id = ? where id = ?", user.userId(), record));
	}

	/**
	 * Every evidence that the first side's lead ever had counts, on whatever intake and however it ended, also what nobody had
	 * accepted: its recorder, the creator of its record, and who typed a phone of it that nobody has checked.
	 */
	@Test
	void heldSide_endedEvidenceOfTheFirst_recorderStillExcluded() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		TestUser corrector = staff("Held Corrector", "SALES_MANAGER");
		TestUser creator = staff("Held Creator", "SALES_MANAGER");
		TestUser typer = staff("Held Typer", "SALES_MANAGER");
		TestUser recorder = staff("Held Recorder", "SALES_MANAGER");
		TestUser typerOfChecked = staff("Held Typer Of Checked", "SALES_MANAGER");
		Passed earlier = waiting("Held Earlier Intake", paper.record(recordPhone()), 20_000);
		corrected(corrector, earlier.leadId());
		Passed winner = newSurvey(earlier, "Held Ended Winner");
		selected(winner.leadId(), winner.spaceIds());
		String replaced = unchecked();
		createdBy(replaced, creator);
		paper.waiting(intakeId(winner.leadId()), replaced);
		String refused = unchecked();
		phoneTypedBy(refused, typer);
		paper.refuse(paper.waiting(intakeId(winner.leadId()), refused), "OTHER", "NOT_ASKED", manager.userId());
		String record = paper.record(recordPhone());
		phoneTypedBy(record, typerOfChecked);
		String last = paper.accepted(intakeId(winner.leadId()), record, Instant.now().minusSeconds(14_400));
		recordedBy(last, recorder);
		Passed waiting = waiting("Held Ended", paper.record(recordPhone()), 7200);
		String lead = waiting.leadId();
		paper.pairDecided(intakeId(lead), intakeId(winner.leadId()));
		List<TestUser> withAPart = List.of(corrector, creator, typer, recorder);
		JsonNode context = waitsForCheck(lead);
		for (TestUser caller : withAPart) {
			assertShutOut(caller, lead, context);
		}

		paper.stopAll(record);
		for (TestUser caller : withAPart) {
			assertShutOut(caller, lead, context);
		}
		paper.withdraw(last, Instant.now());
		for (TestUser caller : withAPart) {
			assertShutOut(caller, lead, context);
		}

		// Thirty days after its end the record forgets the landlord, and not who worked on it
		assertEquals(1, jdbc.update("update landlord_parties set discarded_at = ? where id = ?",
				Timestamp.from(Instant.now().minus(Duration.ofDays(31))), refused));
		cleanUp.run();
		assertNotNull(party(refused).get("forgotten_at"));
		for (TestUser caller : withAPart) {
			assertShutOut(caller, lead, context);
		}

		SurveyApiTestSupport.ok(checkContext(typerOfChecked, lead));
		SurveyApiTestSupport.ok(accept(manager, lead, meetingNow(context)));
		for (TestUser caller : withAPart) {
			assertCannotCancel(caller, lead);
		}
		// They checked and refused there before, which is no part
		paperCancelled(manager, lead);
	}

	/** A recheck of the contact comes first (PL-45): whoever is independent of the record reads what that needs, and no more. */
	@Test
	void heldSide_recheckDue_partInOtherSide_readsTheRecheckAlone() throws Exception {
		Pair pair = held("Held Recheck");
		String lead = pair.waiting().leadId();
		TestUser worker = workerOf("Held Recheck Worker", pair.winner());
		assertRefused(403, "CASE_NOT_ALLOWED", checkContext(worker, lead));
		contactChanged(admin, lead, null, recordPhone());
		int denied = accessRows(lead, DENIED);

		Result answer = checkContext(worker, lead);

		SurveyApiTestSupport.ok(answer);
		assertTrue(answer.body().path("recheckOnly").asBoolean());
		assertTrue(answer.body().path("recheck").path("mayRecheck").asBoolean());
		assertEquals(pair.waitingProof(), answer.body().path("proofId").asString());
		for (String field : PaperCheckContextApiPostgresTest.OF_THE_CHECK) {
			assertTrue(answer.body().has(field) && answer.body().path(field).isNull(), field);
		}
		assertFalse(checkContextOk(manager, lead).path("recheckOnly").asBoolean(true));
		assertEquals(denied, accessRows(lead, DENIED));
		assertNothingStored(403, "CASE_NOT_ALLOWED", lead, () -> accept(worker, lead, meetingNow(answer.body())));

		SurveyApiTestSupport.ok(checkContact(worker, lead, contactCheck(pair.waitingProof(), "NEW_CONTACT")));
		assertRefused(403, "CASE_NOT_ALLOWED", checkContext(worker, lead));
	}
}
