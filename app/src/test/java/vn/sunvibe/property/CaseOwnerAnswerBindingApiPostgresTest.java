package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * Evidence after "same person" belongs to the record that the answer named, whatever number the Sale types, and it is accepted
 * through that record's own phone or in person (property-create paper-owner spec 4.4, 4.5, PL-35, PL-40), with the switch on.
 * Needs Docker.
 */
class CaseOwnerAnswerBindingApiPostgresTest extends CaseAnswerApiTestBase {

	private static final String NAME = "Lê Thị Ràng Buộc";

	@Override
	String phonePrefix() {
		return "0818";
	}

	private String phoneOf(String record) {
		return (String) party(record).get("phone");
	}

	/** An intake that "same person" led from its landlord's record to the record of a home. */
	private Asked led(String text) throws Exception {
		Asked asked = asked(text);
		ruledSame(asked.caseId(), SAME);
		return asked;
	}

	/** The same towards an open winner, whose owner is known while its acceptance stands. */
	private record LedToWinner(Passed waiting, String record, String proofId, Passed winner, String winnerRecord,
							   String winnerProof) {

		String leadId() {
			return waiting.leadId();
		}
	}

	private LedToWinner ledToWinner(String text) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String winnerRecord = paper.record(recordPhone());
		String record = paper.record(recordPhone());
		Passed winner = waiting(text + " Winner", winnerRecord, 14_400);
		Passed waiting = waiting(text, record, 7200);
		String proofId = proofInForce(waiting.leadId());
		String caseId = paper.pairOpen(intakeId(waiting.leadId()), intakeId(winner.leadId()));
		SurveyApiTestSupport.ok(decide(manager, caseId, decision(caseId, "SAME_ASSET", intakeId(winner.leadId()), SAME)));
		return new LedToWinner(waiting, record, proofId, winner, winnerRecord, proofInForce(winner.leadId()));
	}

	/** The Sale records this number, and the evidence belongs to this record. */
	private void assertRecordedFor(String record, String leadId, String phone) throws Exception {
		recorded(leadId, NAME, phone);
		assertEquals(record, partyOf(leadId));
		assertEquals(phone, evidenceInForce(leadId).get("typed_phone"));
		assertEquals(NAME, evidenceInForce(leadId).get("name_on_document"));
	}

	// ==================== the next evidence ====================

	@Test
	void samePerson_bindsNextEvidence() throws Exception {
		Asked asked = led("Binds Next");
		String third = paperOwners().record(recordPhone());
		String unknown = recordPhone();
		Map<String, Object> target = party(asked.home().record());
		Map<String, Object> untouched = party(third);

		for (String typed : List.of(phoneOf(asked.record()), unknown, phoneOf(third), phoneOf(asked.home().record()))) {
			assertRecordedFor(asked.home().record(), asked.leadId(), typed);
		}

		assertEquals(List.of(), recordsWith(unknown));
		assertEquals(target, party(asked.home().record()));
		assertEquals(untouched, party(third));
	}

	/** Two leads with one history typed the same; an answer leads only the first one to a record that somebody else has. */
	@Test
	void samePerson_saleSeesNoPhone() throws Exception {
		Asked bound = led("Sees Nothing");
		Asked free = led("Sees Nothing");
		paperOwners().cancel(answeredProof(free), Instant.now());
		String typed = recordPhone();

		Result first = record(bound.leadId(), NAME, typed);
		Result second = record(free.leadId(), NAME, typed);

		assertEquals(200, first.status(), first.rawBody());
		assertEquals(bound.home().record(), partyOf(bound.leadId()));
		assertNotEquals(free.home().record(), partyOf(free.leadId()));
		assertEquals(comparable(second, free.waiting()), comparable(first, bound.waiting()));
		String stored = phoneOf(bound.home().record());
		for (String path : List.of("", "/landlord")) {
			Result ofBound = api.get(sale, base(bound.leadId()) + path);
			Result ofFree = api.get(sale, base(free.leadId()) + path);
			assertEquals(200, ofBound.status(), path);
			assertEquals(withoutTimes(comparable(ofFree, free.waiting())), withoutTimes(comparable(ofBound, bound.waiting())), path);
			for (String hidden : List.of(stored, stored.substring(3), bound.home().record(), "Record Holder")) {
				assertFalse(ofBound.rawBody().contains(hidden), ofBound.rawBody());
			}
		}
	}

	private String answeredProof(Asked asked) {
		return (String) answersOf(asked.caseId()).getLast().get("waiting_proof_id");
	}

	/** Each lead has its own evidence, recorded at its own time. */
	private static String withoutTimes(List<Object> answer) {
		return answer.toString().replaceAll("\"\\d{4}-\\d\\d-\\d\\dT[^\"]+\"", "TIME")
				.replaceAll("\"proofId\":\"[0-9A-Z]{26}\"", "PROOF");
	}

	// ==================== the check ====================

	private void linkedAndCompleted(Asked asked) throws Exception {
		assertForcedTo(asked.leadId(), asked.home().propertyId());
		readyToLinkThere(asked.waiting(), asked.home().propertyId());
		completed(asked.leadId());
		assertEquals(asked.home().propertyId(), intakeRow(asked.leadId()).get("result_property_id"));
		assertNotDisputed(asked.home().leadId());
	}

	@Test
	void samePerson_thenAcceptAndLink_ok() throws Exception {
		Asked called = led("Then Called");
		recorded(called.leadId(), NAME, phoneOf(called.record()));
		SurveyApiTestSupport.ok(accept(admin, called.leadId(),
				call(checkContextOk(admin, called.leadId()), "LANDLORD", "LEAD_PHONE", "LANDLORD_PHONE")));
		linkedAndCompleted(called);

		Asked met = led("Then Met");
		recorded(met.leadId(), NAME, recordPhone());
		accepted(admin, met.leadId());
		linkedAndCompleted(met);
	}

	/** The Sale typed the lead's own phone: a call to it alone never reached the record's phone. */
	@Test
	void samePerson_acceptByTypedNumber_400() throws Exception {
		Asked asked = led("Typed Number Only");
		String leadPhone = jdbc.queryForObject("select phone_normalized from owner_leads where id = ?", String.class, asked.leadId());
		assertRecordedFor(asked.home().record(), asked.leadId(), leadPhone);
		JsonNode context = checkContextOk(admin, asked.leadId());

		assertNothingStored(400, "PAPER_CHECK_INCOMPLETE", asked.leadId(),
				() -> accept(admin, asked.leadId(), call(context, "LANDLORD", "LEAD_PHONE")), "numbersUsed");
	}

	private boolean boundByAnswer(String leadId) throws Exception {
		JsonNode context = checkContextOk(admin, leadId);
		assertTrue(context.path("boundByAnswer").isBoolean(), context.toString());
		return context.path("boundByAnswer").asBoolean();
	}

	@Test
	void context_boundByAnswer() throws Exception {
		Passed plain = selectedHouse("Context Plain");
		recorded(plain.leadId(), NAME, recordPhone());
		assertFalse(boundByAnswer(plain.leadId()));

		LedToWinner led = ledToWinner("Context Bound");
		assertRecordedFor(led.winnerRecord(), led.leadId(), recordPhone());
		assertTrue(boundByAnswer(led.leadId()));
		assertTrue(checkContextOk(admin, led.leadId()).path("phoneDiffers").asBoolean());

		paperOwners().cancel(led.winnerProof(), Instant.now());
		assertFalse(boundByAnswer(led.leadId()));
	}

	@Test
	void refuse_phoneOutdatedOnBound_400() throws Exception {
		LedToWinner led = ledToWinner("Outdated On Bound");
		assertRecordedFor(led.winnerRecord(), led.leadId(), recordPhone());
		JsonNode context = checkContextOk(admin, led.leadId());

		assertNothingStored(400, "PAPER_CHECK_INCOMPLETE", led.leadId(),
				() -> refusePaper(admin, led.leadId(), refusal(context, "PHONE_OUTDATED")), "reason");

		paperOwners().cancel(led.winnerProof(), Instant.now());
		paperRefused(admin, led.leadId(), "PHONE_OUTDATED");
	}

	// ==================== what it covers, and for how long ====================

	@Test
	void samePerson_newScope_bindsNothing() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed parts = fixture.parts(leader, sale, "WHOLE_BUILDING", unique("Bound New Scope"), "P101", "P102");
		String record = paper.record(recordPhone());
		selected(parts.leadId(), parts.spaceIds().subList(0, 1));
		paper.accepted(intakeId(parts.leadId()), record, Instant.now().minusSeconds(7200));
		Home home = home("Bound New Scope Home");
		ruledSame(openCase(parts.leadId(), home), SAME);

		selected(parts.leadId(), parts.spaceIds().subList(1, 2));
		assertRecordedFor(record, parts.leadId(), phoneOf(record));

		selected(parts.leadId(), parts.spaceIds().subList(0, 1));
		assertRecordedFor(home.record(), parts.leadId(), phoneOf(record));
	}

	/** Bound to the winner's record, then, while that winner was away, from there to a second one: the later one was checked. */
	@Test
	void samePerson_twoBoundRecords_latestDecides() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		LedToWinner led = ledToWinner("Two Bound");
		String bound = acceptedNow(led.leadId(), led.winnerRecord());
		paper.withdraw(led.winnerProof(), Instant.now());
		Home second = home("Two Bound Second Home");
		String secondCase = paper.caseDecided(intakeId(led.leadId()), second.propertyId());
		answered(admin, secondCase, bound, SAME);
		String checked = acceptedNow(led.leadId(), second.record());
		acceptedNow(led.winner().leadId(), led.winnerRecord());
		paper.withdraw(checked, Instant.now());

		assertRecordedFor(second.record(), led.leadId(), phoneOf(led.record()));
	}

	/** Corrected evidence of the winner waits for its check: that says nothing new about who the winner's landlord is. */
	@Test
	void answer_whileWinnerCorrects_stillCounts() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		LedToWinner led = ledToWinner("Winner Corrects");
		paper.correct(led.winnerProof(), Instant.now());
		paper.waiting(intakeId(led.winner().leadId()), led.winnerRecord());

		assertRecordedFor(led.winnerRecord(), led.leadId(), phoneOf(led.record()));

		paper.cancel(led.winnerProof(), Instant.now());
		assertRecordedFor(led.record(), led.leadId(), phoneOf(led.record()));
	}

	/** The acceptance that the answer speaks of reached the wrong person, so the answer says nothing. */
	/** An "other person" answer outlives the evidence it was given about, but not the acceptance (property-create BR-28). */
	@Test
	void cancel_deadProof_answerStopsCounting() throws Exception {
		for (String end : List.of("withdrawal", "stop")) {
			Asked asked = asked("Answer Of A Dead One");
			ruledSame(asked.caseId(), OTHER);
			assertDisputed(asked.home().leadId());
			String proof = proofInForce(asked.leadId());
			if ("withdrawal".equals(end)) {
				homeWithdrawn(leader, asked.leadId());
			} else {
				everyHomeStopped(leader, asked.leadId(), proof);
			}
			assertDisputed(asked.home().leadId());

			SurveyApiTestSupport.ok(cancelPaper(admin, asked.leadId(), cancellation(proof,
					(Long) party(asked.record()).get("version"), versionOf(admin, asked.leadId()))));

			assertNotDisputed(asked.home().leadId());
		}
	}

	@Test
	void cancel_answerStopsCounting() throws Exception {
		Asked asked = led("Answer Of A Cancelled One");
		paperCancelled(admin, asked.leadId());

		recorded(asked.leadId(), NAME, recordPhone());

		assertNotEquals(asked.home().record(), partyOf(asked.leadId()));
		assertNotDisputed(asked.home().leadId());
	}

	@Test
	void bindingAnswerCorrected_nextEvidenceNamesTheSecondRecord() throws Exception {
		Asked first = asked("Next Record");
		String own = proofInForce(first.leadId());
		Home second = home("Next Record Second Home");
		String secondCase = openCase(first.leadId(), second);
		ruledSame(secondCase, OTHER);
		ruledSame(first.caseId(), SAME);
		answered(admin, secondCase, own, SAME);
		assertRecordedFor(first.home().record(), first.leadId(), phoneOf(first.record()));

		answered(admin, first.caseId(), own, OTHER);

		assertRecordedFor(second.record(), first.leadId(), phoneOf(first.record()));
	}

	@Test
	void samePerson_aboutSomebodyElse_ownNumberNamesTheLandlord() throws Exception {
		Asked first = led("Own Number");
		String own = answeredProof(first);
		String bound = acceptedNow(first.leadId(), first.home().record());
		Home second = home("Own Number Second Home");
		answered(admin, paperOwners().caseDecided(intakeId(first.leadId()), second.propertyId()), bound, SAME);
		paperOwners().withdraw(bound, Instant.now());

		answered(admin, first.caseId(), own, OTHER);

		assertRecordedFor(first.record(), first.leadId(), phoneOf(first.record()));
	}

	// ==================== a lead with a result ====================

	private void assertNotOfResult(String leadId, String phone) throws Exception {
		int logged = accessRows(leadId, "LANDLORD_NOT_OF_RESULT");
		int tried = attempts(leadId);

		assertRefused(409, "LANDLORD_NOT_OF_RESULT", record(leadId, NAME, phone));

		assertEquals(logged + 1, accessRows(leadId, "LANDLORD_NOT_OF_RESULT"));
		assertEquals(tried + 1, attempts(leadId));
	}

	/** The lead was completed through the answer; the number of its own paper finds the record of its result again. */
	@Test
	void samePerson_resultEnded_sameNumberBindsAgain() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Asked asked = led("Result Again");
		String typed = phoneOf(asked.record());
		recorded(asked.leadId(), NAME, typed);
		accepted(admin, asked.leadId());
		linkedAndCompleted(asked);
		// Ended, not withdrawn: a checker accepts nothing behind a withdrawal
		voided(proofInForce(asked.leadId()));

		assertRecordedFor(asked.home().record(), asked.leadId(), typed);
		assertTrue(boundByAnswer(asked.leadId()));
		assertNotOfResult(asked.leadId(), recordPhone());
		assertNotOfResult(asked.leadId(), phoneOf(paper.record(recordPhone())));
		accepted(admin, asked.leadId());

		paper.withdraw(proofInForce(asked.home().leadId()), Instant.now());
		Passed later = newSurvey(asked.waiting(), "Result Again Later");
		selected(later.leadId(), later.spaceIds());
		assertRecordedFor(asked.home().record(), later.leadId(), typed);
		assertTrue(boundByAnswer(later.leadId()));
	}

	/** A completed result of the last record, whose evidence is over; its row waited in one case for each step to it. */
	private record Chain(Passed passed, List<String> records, List<String> cases, List<String> proofs) {

		String leadId() {
			return passed.leadId();
		}
	}

	private Chain chain(String text, int answers) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed passed = house(unique(text));
		onAccountPath(() -> createdHouse(passed, owner()));
		String intakeId = intakeId(passed.leadId());
		List<String> records = new ArrayList<>(List.of(paper.record(recordPhone())));
		List<String> cases = new ArrayList<>();
		List<String> proofs = new ArrayList<>();
		for (int step = 0; step < answers; step++) {
			String next = paper.record(recordPhone());
			proofs.add(paper.accepted(intakeId, records.getLast(), Instant.now().minusSeconds(9000L - 60 * step)));
			cases.add(paper.caseDecided(intakeId, homeOf(next, text + " Home " + step).propertyId()));
			paper.answered(cases.getLast(), proofs.getLast(), OwnerRef.party(next), SAME);
			records.add(next);
		}
		paper.withdraw(paper.paperResult(passed.leadId(), records.getLast(), Instant.now().minusSeconds(600)), Instant.now());
		return new Chain(passed, records, cases, proofs);
	}

	@Test
	void resultEnded_throughTwoAnswers_ok() throws Exception {
		Chain chain = chain("Two Answers", 2);

		assertRecordedFor(chain.records().getLast(), chain.leadId(), phoneOf(chain.records().getFirst()));
	}

	/** Answers can lead in a circle: from one of its records to the other and back, and never to the result. */
	@Test
	void resultEnded_answersInACircle_refused() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Chain chain = chain("Circle", 1);
		String intakeId = intakeId(chain.leadId());
		String one = paper.record(recordPhone());
		String two = paper.record(recordPhone());
		for (List<String> step : List.of(List.of(one, two), List.of(two, one))) {
			String proofId = paper.accepted(intakeId, step.getFirst(), Instant.now().minusSeconds(300));
			String caseId = paper.caseDecided(intakeId, homeOf(step.getLast(), "Circle Home").propertyId());
			paper.answered(caseId, proofId, OwnerRef.party(step.getLast()), SAME);
			paper.withdraw(proofId, Instant.now());
		}

		assertNotOfResult(chain.leadId(), phoneOf(one));
		assertRecordedFor(chain.records().getLast(), chain.leadId(), phoneOf(chain.records().getFirst()));
	}

	@Test
	void resultEnded_correctedOrCancelled_refused() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Chain corrected = chain("Chain Corrected", 1);
		paper.answered(corrected.cases().getFirst(), corrected.proofs().getFirst(), OwnerRef.party(corrected.records().getLast()),
				OTHER);
		assertNotOfResult(corrected.leadId(), phoneOf(corrected.records().getFirst()));

		Chain cancelled = chain("Chain Cancelled", 1);
		paper.cancel(cancelled.proofs().getFirst(), Instant.now());
		assertNotOfResult(cancelled.leadId(), phoneOf(cancelled.records().getFirst()));
	}

	/** The other lead's landlord was led to the owner of this result: that says nothing about whom this lead may name. */
	@Test
	void resultEnded_landlordOfACaseItWon_refused() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Chain chain = chain("Chain Winner", 1);
		String loserRecord = paper.record(recordPhone());
		Passed loser = waiting("Chain Loser", loserRecord, 7200);
		String caseId = paper.pairDecided(intakeId(loser.leadId()), intakeId(chain.leadId()));
		paper.answered(caseId, proofInForce(loser.leadId()), OwnerRef.party(chain.records().getLast()), SAME);

		assertNotOfResult(chain.leadId(), phoneOf(loserRecord));
	}

	// ==================== while a command waits ====================

	/** The winner's acceptance is cancelled on its own lead while a command about the bound evidence waits for the record. */
	private Hold cancellingWinner(LedToWinner led) throws Exception {
		return new Hold(() -> {
			jdbc.queryForList("select id from landlord_parties where id = ? for no key update", led.winnerRecord());
			jdbc.update("update inventory_owner_proofs set cancelled_at = ?, cancelled_by_user_id = ?, cancel_basis = 'Wrong person',"
					+ " voided_at = ? where id = ?", Timestamp.from(Instant.now()), admin.userId(), Timestamp.from(Instant.now()),
					led.winnerProof());
		});
	}

	@Test
	void accept_boundNoLonger_409() throws Exception {
		LedToWinner led = ledToWinner("Bound No Longer");
		assertRecordedFor(led.winnerRecord(), led.leadId(), phoneOf(led.record()));
		Map<String, Object> body = meeting(checkContextOk(admin, led.leadId()));
		Map<String, Object> evidence = evidenceInForce(led.leadId());
		Future<Result> late;

		try (Hold cancellation = cancellingWinner(led)) {
			late = executor.submit(() -> accept(admin, led.leadId(), body));
			awaitWaiters(1);
		}

		assertRefused(409, "LANDLORD_PHONE_DIFFERS", late.get(60, TimeUnit.SECONDS));
		assertEquals(evidence, evidenceInForce(led.leadId()));
	}

	@Test
	void record_boundNoLonger_ownRecord() throws Exception {
		LedToWinner led = ledToWinner("Recorded No Longer Bound");
		String typed = phoneOf(led.record());
		Map<String, Object> body = evidence(NAME, typed, versionOf(sale, led.leadId()));
		Future<Result> late;

		try (Hold cancellation = cancellingWinner(led)) {
			late = executor.submit(() -> record(sale, led.leadId(), body));
			awaitWaiters(1);
		}

		SurveyApiTestSupport.ok(late.get(60, TimeUnit.SECONDS));
		assertEquals(led.record(), partyOf(led.leadId()));
	}

	// ==================== the record that an answer names ====================

	/** Evidence alone would let a typing error be corrected on the record; an answer speaks of who the record is. */
	@Test
	void record_answerNamesTheRecord_notCorrectedInPlace() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Asked asked = asked("Named By An Answer");
		String proofId = proofInForce(asked.leadId());
		ruledSame(asked.caseId(), OTHER);
		paper.cancel(proofId, Instant.now());
		jdbc.update("update landlord_parties set checked_at = null where id = ?", asked.record());
		paper.waiting(intakeId(asked.leadId()), asked.record());
		String phone = phoneOf(asked.record());
		String typed = recordPhone();

		recorded(asked.leadId(), NAME, typed);

		assertNotEquals(asked.record(), partyOf(asked.leadId()));
		assertEquals(typed, phoneOf(partyOf(asked.leadId())));
		assertEquals(phone, phoneOf(asked.record()));
		assertEquals("Record Holder", party(asked.record()).get("full_name"));
	}
}
