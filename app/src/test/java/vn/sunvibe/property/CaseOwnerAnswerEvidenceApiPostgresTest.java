package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * What an answer about two owners does to the evidence of the intake that waits (property-create paper-owner spec 4.10, PL-35,
 * PL-36, PL-37), given with the decision or after it, with the switch on. Needs Docker.
 */
class CaseOwnerAnswerEvidenceApiPostgresTest extends CaseAnswerApiTestBase {

	private static final String NAME = "Lê Thị Giấy Tờ";

	@Override
	String phonePrefix() {
		return "0825";
	}

	// ==================== the evidence and its row ====================

	/** The latest answer of the case ended this evidence: with its own time, and an open row starts again. */
	private void assertEnded(String proofId, String caseId, String leadId) {
		Map<String, Object> proof = proofRow(proofId);
		assertNotNull(proof.get("voided_at"), "the evidence is still in force");
		assertEquals(answersOf(caseId).getLast().get("answered_at"), proof.get("voided_at"));
		assertNull(proof.get("withdrawn_at"));
		assertNull(proof.get("cancelled_at"));
		Map<String, Object> row = intakeRow(leadId);
		assertEquals("DRAFT", row.get("status"));
		assertNull(row.get("target_mode"));
		assertNull(row.get("availability"));
	}

	private void assertInForce(String proofId, String leadId) {
		assertEquals(proofId, evidenceInForce(leadId).get("id"));
		assertNull(proofRow(proofId).get("voided_at"));
	}

	/** An intake with a target and today's availability, and an open case about this home. */
	private Asked askedWithTarget(String text) throws Exception {
		Home home = home(text + " Home");
		String record = paperOwners().record(recordPhone());
		Passed waiting = waiting(text, record, 7200);
		SurveyApiTestSupport.ok(createTarget(waiting.leadId(), null));
		available(waiting.leadId(), waiting.spaceIds(), "VACANT");
		assertNotNull(intakeRow(waiting.leadId()).get("target_mode"));
		return new Asked(waiting, record, home, openCase(waiting.leadId(), home));
	}

	@Test
	void samePerson_openRow_evidenceEnds() throws Exception {
		Asked decided = askedWithTarget("Ends By Decision");
		String undecided = openCase(decided.leadId(), home("Ends Undecided Home"));
		String proofId = proofInForce(decided.leadId());

		ruledSame(decided.caseId(), SAME);

		assertEnded(proofId, decided.caseId(), decided.leadId());
		assertEquals("CLOSED", caseRow(undecided).get("status"));
		assertNotDisputed(decided.home().leadId());

		Asked corrected = askedWithTarget("Ends By Correction");
		String first = proofInForce(corrected.leadId());
		ruledSame(corrected.caseId(), OTHER);
		assertInForce(first, corrected.leadId());
		assertWaits(corrected.leadId());
		Object version = intakeRow(corrected.leadId()).get("version");

		answered(admin, corrected.caseId(), first, SAME);

		assertEnded(first, corrected.caseId(), corrected.leadId());
		assertEquals((Long) version + 1, intakeRow(corrected.leadId()).get("version"));
		assertNotDisputed(corrected.home().leadId());
	}

	@Test
	void answer_oneInstantForBoth() throws Exception {
		Asked asked = asked("One Instant");
		String proofId = proofInForce(asked.leadId());

		ruledSame(asked.caseId(), SAME);
		String again = acceptedNow(asked.leadId(), asked.record());
		answered(manager, asked.caseId(), again, SAME);

		List<Map<String, Object>> answers = answersOf(asked.caseId());
		assertEquals(answers.get(0).get("answered_at"), proofRow(proofId).get("voided_at"));
		assertEquals(answers.get(0).get("answered_at"), caseRow(asked.caseId()).get("decided_at"));
		assertEquals(answers.get(1).get("answered_at"), proofRow(again).get("voided_at"));
	}

	/** The next evidence has to wait there, but nothing shuts it out. */
	@Test
	void samePerson_targetNotUsable_evidenceEnds() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		for (String kind : List.of("stopped", "in recheck", "without a number")) {
			Asked asked = asked("Target " + kind);
			String record = asked.home().record();
			switch (kind) {
				case "stopped" -> paper.stopAll(record);
				case "in recheck" -> paper.recheck(record, Instant.now());
				default -> {
					paper.recheck(record, Instant.now());
					paper.phone(record, null);
				}
			}
			String proofId = proofInForce(asked.leadId());

			ruledSame(asked.caseId(), SAME);

			assertEnded(proofId, asked.caseId(), asked.leadId());
		}
	}

	@Test
	void samePerson_switchOff_evidenceEnds() throws Exception {
		Asked asked = asked("Switch Off");
		String proofId = proofInForce(asked.leadId());

		onAccountPath(() -> {
			ruledSame(asked.caseId(), OTHER);
			answered(admin, asked.caseId(), proofId, SAME);
			return null;
		});

		assertEnded(proofId, asked.caseId(), asked.leadId());
	}

	/** The intake is bound to the home's record; another landlord whose evidence came later is the same person too. */
	@Test
	void samePerson_twoLandlordsOfOnePair_evidenceEnds() throws Exception {
		Asked asked = asked("Two Landlords");
		ruledSame(asked.caseId(), SAME);
		String later = acceptedNow(asked.leadId(), paperOwners().record(recordPhone()));
		assertWaits(asked.leadId());
		assertDisputed(asked.home().leadId());

		answered(manager, asked.caseId(), later, SAME);

		assertEnded(later, asked.caseId(), asked.leadId());
		assertNotDisputed(asked.home().leadId());
	}

	// ==================== where it stays ====================

	private void assertStays(String proofId, String caseId, String leadId) throws Exception {
		assertInForce(proofId, leadId);
		assertEquals(SAME, answersOf(caseId).getLast().get("answer"));
		assertWaits(leadId);
	}

	/** One result goes on beside another, and the home it was compared with is free. */
	@Test
	void samePerson_completedElsewhere_resultStays() throws Exception {
		Home own = home("Own Result");
		Home named = home("Named Home");
		String proofId = proofInForce(own.leadId());
		String caseId = paperOwners().caseDecided(intakeId(own.leadId()), named.propertyId());
		assertDisputed(named.leadId());

		answered(admin, caseId, proofId, SAME);

		assertInForce(proofId, own.leadId());
		assertEquals("COMPLETED", intakeRow(own.leadId()).get("status"));
		assertNotDisputed(own.leadId());
		assertNotDisputed(named.leadId());
	}

	/** The intake was completed on the home because of the answer: with "other person" its evidence is over. */
	@Test
	void otherPerson_afterSame_completedRowEnds() throws Exception {
		Asked asked = asked("Completed On The Home");
		String own = proofInForce(asked.leadId());
		ruledSame(asked.caseId(), SAME);
		String bound = completedOnTheHome(asked);
		Object version = intakeRow(asked.leadId()).get("version");

		answered(admin, asked.caseId(), own, OTHER);

		assertEquals(answersOf(asked.caseId()).getLast().get("answered_at"), proofRow(bound).get("voided_at"));
		Map<String, Object> row = intakeRow(asked.leadId());
		assertEquals("COMPLETED", row.get("status"));
		assertEquals((Long) version + 1, row.get("version"));
		assertEquals(asked.home().propertyId(), row.get("result_property_id"));
		assertEquals("[\"OWNER_NOT_CONFIRMED\"]", blockOk(leader, asked.leadId()).path("readiness").path("reasons").toString());
		assertDisputed(asked.home().leadId());

		answered(manager, asked.caseId(), own, SAME);
		assertNotDisputed(asked.home().leadId());
	}

	/** Evidence of the home's record, and the result on that home. Answers the id of the evidence. */
	private String completedOnTheHome(Asked asked) throws Exception {
		String bound = acceptedNow(asked.leadId(), asked.home().record());
		assertForcedTo(asked.leadId(), asked.home().propertyId());
		readyToLinkThere(asked.waiting(), asked.home().propertyId());
		completed(asked.leadId());
		assertInForce(bound, asked.leadId());
		return bound;
	}

	/** A later intake of a lead with a result, on evidence of the result's landlord. */
	private String acceptedLater(Passed before, Passed later, List<String> spaceIds) throws Exception {
		String record = partyOf(before.leadId());
		selected(later.leadId(), spaceIds);
		return acceptedNow(later.leadId(), record);
	}

	private Passed withResult(String text) throws Exception {
		Passed before = house(unique(text));
		completedOnPaper(before, NAME, recordPhone());
		return before;
	}

	/** The answer is stored and the home is free; a whole home waits behind it, whatever its Sale records. */
	@Test
	void samePerson_leadWithResult_waits() throws Exception {
		Passed before = withResult("With Result");
		Passed later = newSurvey(before, "With Result Later");
		String proofId = acceptedLater(before, later, later.spaceIds());
		Home home = home("With Result Home");
		String caseId = openCase(later.leadId(), home);

		ruledSame(caseId, SAME);

		assertStays(proofId, caseId, later.leadId());
		assertNotDisputed(home.leadId());
		assertRefused(409, "LANDLORD_ALREADY_CHECKED", record(later.leadId(), NAME, recordPhone()));
		assertStays(proofId, caseId, later.leadId());
	}

	@Test
	void samePerson_leadWithResultOfParts_goesOnWithOthers() throws Exception {
		Passed before = withResult("Parts Result");
		fixture.requalify(leader, before.checklistId(), "OTHER");
		Passed later = fixture.revisit(leader, sale, before.leadId(), "PARTS", "WHOLE_BUILDING", unique("Parts Result Later"), "P101",
				"P102");
		String proofId = acceptedLater(before, later, later.spaceIds().subList(0, 1));
		String caseId = openCase(later.leadId(), home("Parts Result Home"));
		ruledSame(caseId, SAME);
		assertStays(proofId, caseId, later.leadId());

		selected(later.leadId(), later.spaceIds().subList(1, 2));

		assertEquals("NONE", blockOk(sale, later.leadId()).path("caseState").asString());
	}

	@Test
	void samePerson_leadWithResult_winnerWithdraws_checkedAgain() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed before = withResult("Winner Withdraws");
		Passed later = newSurvey(before, "Winner Withdraws Later");
		String proofId = acceptedLater(before, later, later.spaceIds());
		Passed winner = waiting("Winner Withdraws Winner", paper.record(recordPhone()), 7200);
		String caseId = paper.pairOpen(intakeId(later.leadId()), intakeId(winner.leadId()));
		SurveyApiTestSupport.ok(decide(manager, caseId, decision(caseId, "SAME_ASSET", intakeId(winner.leadId()), SAME)));
		assertStays(proofId, caseId, later.leadId());

		paper.withdraw(proofInForce(winner.leadId()), Instant.now());

		assertStays(proofId, caseId, later.leadId());
		assertEquals("DRAFT", blockOk(sale, winner.leadId()).path("status").asString());
		recorded(later.leadId(), NAME, (String) party(partyOf(later.leadId())).get("phone"));
		acceptedRightNow(manager, later.leadId());
		assertEquals("OWNER_CONFIRMED", blockOk(sale, later.leadId()).path("status").asString());
	}

	/** The landlord has a home of their own among the cases of this intake: no answer leads them away from it. */
	@Test
	void samePerson_boundElsewhere_evidenceStays() throws Exception {
		Home own = home("Bound Own Home");
		Passed waiting = waiting("Bound Elsewhere", own.record(), 7200);
		String proofId = proofInForce(waiting.leadId());
		paperOwners().caseDecided(intakeId(waiting.leadId()), own.propertyId());
		Home second = home("Bound Second Home");
		String secondCase = openCase(waiting.leadId(), second);
		ruledSame(secondCase, OTHER);

		answered(admin, secondCase, proofId, SAME);

		assertInForce(proofId, waiting.leadId());
		assertForcedTo(waiting.leadId(), own.propertyId());
		assertNotDisputed(second.leadId());
	}

	/** The lead closed after the ruling: its row is over like any row of a closed lead, and the answer sends nobody back to it. */
	@Test
	void samePerson_deadRow_evidenceStays() throws Exception {
		Asked asked = asked("Dead Row");
		String proofId = proofInForce(asked.leadId());
		ruledSame(asked.caseId(), OTHER);
		close(asked.leadId());
		assertInForce(proofId, asked.leadId());

		answered(admin, asked.caseId(), proofId, SAME);

		assertEquals("ABANDONED", intakeRow(asked.leadId()).get("status"));
		assertNotDisputed(asked.home().leadId());
	}

	@Test
	void samePerson_otherSelectionNow_evidenceStays() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed parts = fixture.parts(leader, sale, "WHOLE_BUILDING", unique("Other Selection"), "P101", "P102");
		String record = paper.record(recordPhone());
		selected(parts.leadId(), parts.spaceIds().subList(0, 1));
		paper.accepted(intakeId(parts.leadId()), record, Instant.now().minusSeconds(7200));
		String caseId = openCase(parts.leadId(), home("Other Selection Home"));
		ruledSame(caseId, OTHER);
		selected(parts.leadId(), parts.spaceIds().subList(1, 2));
		String now = acceptedNow(parts.leadId(), record);

		answered(admin, caseId, now, SAME);

		assertInForce(now, parts.leadId());
		assertEquals("OWNER_CONFIRMED", blockOk(sale, parts.leadId()).path("status").asString());
	}

	/** Nothing leads from a record to an account or back, so the intake waits. */
	@Test
	void samePerson_accountSide_evidenceStays() throws Exception {
		TestUser account = owner();
		Asked onPaper = askedAbout("Account Side", homeOfAccount("Account Side Home", account));
		String proofId = proofInForce(onPaper.leadId());
		ruledSame(onPaper.caseId(), SAME);
		assertStays(proofId, onPaper.caseId(), onPaper.leadId());

		Passed ofAccount = ofAccount("Account Waiting", owner(), true);
		String accountProof = (String) evidenceInForce(ofAccount.leadId()).get("id");
		String caseId = openCase(ofAccount.leadId(), home("Account Waiting Home"));
		ruledSame(caseId, SAME);
		assertStays(accountProof, caseId, ofAccount.leadId());
	}

	// ==================== given again, and corrected ====================

	/** A loser that the manager ruled to be the same person as the winner, whose record has another home as well. */
	private record Pair(Passed waiting, String record, String proofId, Passed winner, String winnerPhone, String caseId) {
	}

	private Pair samePersons(String text) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String phone = recordPhone();
		Passed winner = house(unique(text + " Winner"));
		acceptedEvidence(winner, NAME, phone);
		homeOf(partyOf(winner.leadId()), text + " Winners Other Home");
		String record = paper.record(recordPhone());
		Passed waiting = waiting(text, record, 7200);
		String proofId = proofInForce(waiting.leadId());
		String caseId = paper.pairOpen(intakeId(waiting.leadId()), intakeId(winner.leadId()));
		SurveyApiTestSupport.ok(decide(manager, caseId, decision(caseId, "SAME_ASSET", intakeId(winner.leadId()), SAME)));
		return new Pair(waiting, record, proofId, winner, phone, caseId);
	}

	/** While the winner was away, evidence of the first landlord was accepted again: the same answer ends it, its author's too. */
	@Test
	void answer_sameAgain_endsNewEvidence() throws Exception {
		Pair pair = samePersons("Same Again");
		String winnerRecord = partyOf(pair.winner().leadId());
		paperCancelled(admin, pair.winner().leadId());
		String meanwhile = acceptedNow(pair.waiting().leadId(), pair.record());
		assertAnswerRefused(409, "INTAKE_STATE", manager, pair.caseId(), ownerAnswer(pair.caseId(), meanwhile, null, SAME));
		recorded(pair.winner().leadId(), NAME, pair.winnerPhone());
		accepted(admin, pair.winner().leadId());
		String winnerProof = proofInForce(pair.winner().leadId());
		assertEquals(winnerRecord, partyOf(pair.winner().leadId()));

		answered(manager, pair.caseId(), meanwhile, winnerProof, SAME);

		assertEnded(meanwhile, pair.caseId(), pair.waiting().leadId());
		assertAnswerRefused(409, "INTAKE_STATE", manager, pair.caseId(), ownerAnswer(pair.caseId(), meanwhile, winnerProof, SAME));
	}

	/** Nobody knows the winner any more, and "other person" still ends the evidence that names them. */
	@Test
	void answer_correctedWithUnknownOther_ok() throws Exception {
		Pair pair = samePersons("Unknown Other");
		String bound = acceptedNow(pair.waiting().leadId(), partyOf(pair.winner().leadId()));
		paperOwners().withdraw(proofInForce(pair.winner().leadId()), Instant.now());
		assertAnswerRefused(409, "INTAKE_STATE", admin, pair.caseId(), ownerAnswer(pair.caseId(), bound, null, OTHER));

		answered(admin, pair.caseId(), pair.proofId(), OTHER);

		assertEnded(bound, pair.caseId(), pair.waiting().leadId());
	}

	/** "Other person" says nothing about a third landlord, whose evidence is in force by now. */
	@Test
	void otherPerson_evidenceOfAThirdLandlord_stays() throws Exception {
		Asked asked = asked("Third Landlord");
		String own = proofInForce(asked.leadId());
		ruledSame(asked.caseId(), SAME);
		answered(admin, asked.caseId(), own, OTHER);
		answered(manager, asked.caseId(), own, SAME);
		String unrelated = acceptedNow(asked.leadId(), paperOwners().record(recordPhone()));

		answered(admin, asked.caseId(), own, OTHER);

		assertInForce(unrelated, asked.leadId());
	}

	/** Two homes, and "same person" about both: once the first answer is corrected, the second one leads on, at once. */
	@Test
	void bindingAnswerCorrected_nextOneBinds() throws Exception {
		Asked first = asked("Next Binds");
		String own = proofInForce(first.leadId());
		Home second = home("Next Binds Second Home");
		String secondCase = openCase(first.leadId(), second);
		ruledSame(secondCase, OTHER);
		ruledSame(first.caseId(), SAME);
		assertEnded(own, first.caseId(), first.leadId());
		answered(admin, secondCase, own, SAME);
		assertNotDisputed(second.leadId());
		String again = acceptedNow(first.leadId(), first.record());

		answered(admin, first.caseId(), again, OTHER);

		assertEnded(again, first.caseId(), first.leadId());
		assertDisputed(first.home().leadId());
		acceptedNow(first.leadId(), second.record());
		assertWaits(first.leadId());
	}

	/**
	 * The first case led the intake to the first winner's record, and the second one from there to another home. Without the
	 * first answer the second speaks of somebody who is not this landlord.
	 */
	@Test
	void samePerson_aboutSomebodyElse_bindsNothing() throws Exception {
		Asked first = asked("Somebody Else");
		String own = proofInForce(first.leadId());
		ruledSame(first.caseId(), SAME);
		String bound = acceptedNow(first.leadId(), first.home().record());
		Home second = home("Somebody Else Second Home");
		String secondCase = paperOwners().caseDecided(intakeId(first.leadId()), second.propertyId());
		answered(admin, secondCase, bound, SAME);
		assertInForce(bound, first.leadId());
		paperOwners().withdraw(bound, Instant.now());

		answered(admin, first.caseId(), own, OTHER);

		String next = acceptedNow(first.leadId(), first.record());
		assertInForce(next, first.leadId());
		assertWaits(first.leadId());
		assertDisputed(second.leadId());
		answered(manager, secondCase, next, SAME);
		assertEnded(next, secondCase, first.leadId());
	}

	/** An intake that was led to the second record by way of the first winner's, which is away. Answers the evidence of now. */
	private String ledOn(Pair pair, Home second) throws Exception {
		String bound = acceptedNow(pair.waiting().leadId(), partyOf(pair.winner().leadId()));
		String secondCase = paperOwners().caseDecided(intakeId(pair.waiting().leadId()), second.propertyId());
		answered(admin, secondCase, bound, SAME);
		assertInForce(bound, pair.waiting().leadId());
		paperCancelled(admin, pair.winner().leadId());

		answered(admin, secondCase, bound, SAME);

		assertEnded(bound, secondCase, pair.waiting().leadId());
		String led = acceptedNow(pair.waiting().leadId(), second.record());
		assertForcedTo(pair.waiting().leadId(), second.propertyId());
		return led;
	}

	/** The first answer was wrong, so the landlord is neither the first winner nor whoever that one is. */
	@Test
	void samePerson_aboutSomebodyElse_itsEvidenceEnds() throws Exception {
		Pair open = samePersons("Led On Open");
		String led = ledOn(open, home("Led On Open Home"));

		answered(admin, open.caseId(), open.proofId(), OTHER);

		assertEnded(led, open.caseId(), open.waiting().leadId());

		Pair done = samePersons("Led On Completed");
		Home home = home("Led On Completed Home");
		String result = ledOn(done, home);
		readyToLinkThere(done.waiting(), home.propertyId());
		completed(done.waiting().leadId());

		answered(admin, done.caseId(), done.proofId(), OTHER);

		assertEquals(answersOf(done.caseId()).getLast().get("answered_at"), proofRow(result).get("voided_at"));
		assertEquals("COMPLETED", intakeRow(done.waiting().leadId()).get("status"));
	}
}
