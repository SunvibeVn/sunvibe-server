package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.net.http.HttpRequest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * An independent manager answers about the two owners of a decided case, and corrects an answer: who may, about whom, and what
 * is refused (property-create paper-owner spec 4.10, 5.2, 7.1, 7.4, PL-36), with the switch on. Needs Docker.
 */
class CaseOwnerAnswerCommandApiPostgresTest extends CaseAnswerApiTestBase {

	private static final String NAME = "Trần Thị Trả Lời";
	private static final String NOTE = "Compared with passport B1234567";

	@Override
	String phonePrefix() {
		return "0824";
	}

	/** A decided case of a property, and the evidence that it was decided on. */
	private record Decided(Asked asked, String proofId) {

		String caseId() {
			return asked.caseId();
		}

		String leadId() {
			return asked.leadId();
		}

		String homeLead() {
			return asked.home().leadId();
		}
	}

	/** The manager ruled "same asset" and gave this answer. */
	private Decided decided(String text, String answer) throws Exception {
		Asked asked = asked(text);
		String proofId = proofInForce(asked.leadId());
		SurveyApiTestSupport.ok(decideSame(asked.caseId(), answer));
		return new Decided(asked, proofId);
	}

	/** Two open intakes that the manager ruled to be one home, with the evidence of both sides. */
	private record Pair(Passed waiting, Passed winner, String waitingProof, String winnerProof, String winnerRecord, String caseId) {
	}

	private Pair pair(String text) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String winnerRecord = paper.record(recordPhone());
		Passed winner = waiting(text + " Winner", winnerRecord, 14_400);
		Passed waiting = waiting(text, paper.record(recordPhone()), 7200);
		return new Pair(waiting, winner, proofInForce(waiting.leadId()), proofInForce(winner.leadId()), winnerRecord,
				paper.pairOpen(intakeId(waiting.leadId()), intakeId(winner.leadId())));
	}

	private Pair decidedPair(String text, String answer) throws Exception {
		Pair pair = pair(text);
		SurveyApiTestSupport.ok(decide(manager, pair.caseId(), decision(pair.caseId(), "SAME_ASSET", intakeId(pair.winner().leadId()),
				answer)));
		return pair;
	}

	// ==================== who and what ====================

	@Test
	void answer_byRole() throws Exception {
		Decided decided = decided("Answer Roles", OTHER);
		Map<String, Object> body = ownerAnswer(decided.caseId(), decided.proofId(), null, SAME);

		for (TestUser nobody : List.of(sale, leader, staff("Answer Leader", "SALE_LEADER"), owner())) {
			assertEquals(403, answer(nobody, decided.caseId(), body).status());
		}
		assertEquals(401, answer(null, decided.caseId(), body).status());
		assertEquals(0, accessRows(decided.leadId(), DENIED), "the role alone is no attempt on somebody's evidence");

		SurveyApiTestSupport.ok(answer(admin, decided.caseId(), body));
		answered(staff("Answer Super", "SUPER_ADMIN"), decided.caseId(), decided.proofId(), OTHER);
	}

	private Result notJson(TestUser caller, String caseId) throws Exception {
		return api.send(api.request(caller, CASES + "/" + caseId + "/owner-answers").header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString("{no json")).build());
	}

	@Test
	void answer_roleBeforeBody() throws Exception {
		for (TestUser caller : List.of(sale, leader, owner())) {
			Result answer = notJson(caller, UNKNOWN_ID);
			assertEquals(403, answer.status(), answer.rawBody());
			assertFalse(answer.rawBody().contains("MALFORMED_REQUEST"), answer.rawBody());
		}
		assertRefused(400, "MALFORMED_REQUEST", notJson(manager, UNKNOWN_ID));
	}

	@Test
	void answer_unknownField_400() throws Exception {
		Decided decided = decided("Answer Fields", OTHER);
		Map<String, Object> good = ownerAnswer(decided.caseId(), decided.proofId(), null, SAME);

		for (String field : List.of("identityNumber", "ownerAnswer", "Basis", "partyId")) {
			Result answer = assertAnswerRefused(400, "VALIDATION_FAILED", admin, decided.caseId(), with(good, field, "079000000000"),
					field);
			assertFalse(answer.rawBody().contains("079000000000"), answer.rawBody());
		}
		for (String field : List.of("proofId", "answer", "basis", "expectedVersion")) {
			Map<String, Object> without = new LinkedHashMap<>(good);
			without.remove(field);
			assertAnswerRefused(400, "VALIDATION_FAILED", admin, decided.caseId(), without, field);
			assertAnswerRefused(400, "VALIDATION_FAILED", admin, decided.caseId(), with(good, field, null), field);
		}
		for (String value : List.of("MAYBE", "same_person", "")) {
			assertAnswerRefused(400, "MALFORMED_REQUEST", admin, decided.caseId(), with(good, "answer", value));
		}
		Result named = assertAnswerRefused(400, "VALIDATION_FAILED", admin, decided.caseId(), with(good, "basis", NOTE), "basis");
		assertFalse(named.rawBody().contains("B1234567"), named.rawBody());
		assertAnswerRefused(400, "VALIDATION_FAILED", admin, decided.caseId(), with(good, "basis", "x".repeat(2001)), "basis");

		Map<String, Object> withoutOther = new LinkedHashMap<>(good);
		withoutOther.remove("otherProofId");
		SurveyApiTestSupport.ok(answer(admin, decided.caseId(), withoutOther));
	}

	// ==================== independence ====================

	private Result assertExcluded(TestUser caller, Decided decided) throws Exception {
		return assertAnswerRefused(403, "CASE_NOT_ALLOWED", caller, decided.caseId(),
				ownerAnswer(decided.caseId(), decided.proofId(), null, SAME));
	}

	private interface Part {
		void of(TestUser user) throws Exception;
	}

	/** Each user has one part in one of the sides, and nothing else. */
	@Test
	void answer_independence_eachExclusion() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Decided decided = decided("Answer Exclusions", OTHER);
		String record = decided.asked().record();
		String homeRecord = decided.asked().home().record();
		String later = paper.record(recordPhone());
		String waiting = paper.waiting(intakeId(decided.leadId()), later);

		Map<String, Part> parts = new LinkedHashMap<>();
		parts.put("the lead of the waiting intake", user -> workedOn(decided.leadId(), user));
		parts.put("the lead of the home", user -> workedOn(decided.homeLead(), user));
		parts.put("the evidence that the case was decided on", user -> recordedBy(decided.proofId(), user));
		parts.put("the evidence that waits now", user -> recordedBy(waiting, user));
		parts.put("the evidence of the home", user -> recordedBy(proofInForce(decided.homeLead()), user));
		parts.put("the record of the waiting intake", user -> createdBy(record, user));
		parts.put("the record of the home", user -> createdBy(homeRecord, user));
		parts.put("the record that waits now", user -> createdBy(later, user));
		int number = 0;
		for (Map.Entry<String, Part> part : parts.entrySet()) {
			TestUser user = staff("Excluded " + ++number, "SALES_MANAGER");
			part.getValue().of(user);
			assertAnswerRefused(403, "CASE_NOT_ALLOWED", user, decided.caseId(),
					ownerAnswer(decided.caseId(), decided.proofId(), null, SAME));
		}

		TestUser typer = staff("Excluded Typer", "SALES_MANAGER");
		jdbc.update("update landlord_parties set phone_by_user_id = ?, checked_at = null where id = ?", typer.userId(), homeRecord);
		assertExcluded(typer, decided);
		jdbc.update("update landlord_parties set checked_at = ? where id = ?", Timestamp.from(Instant.now()), homeRecord);
		answered(typer, decided.caseId(), decided.proofId(), SAME);
	}

	@Test
	void answer_excludedCaller_403_logged() throws Exception {
		TestUser creator = staff("Answer Creator", "SALES_MANAGER");
		Decided decided = decided("Answer Denied", OTHER);
		createdBy(decided.asked().home().record(), creator);

		whileLogFails(DENIED, () -> assertExcluded(creator, decided));
		assertEquals(0, accessRows(decided.leadId(), DENIED));
		assertExcluded(creator, decided);
		assertExcluded(creator, decided);

		Map<String, Object> row = jdbc.queryForMap("select * from inventory_access_logs where lead_id = ? and action = ?",
				decided.leadId(), DENIED);
		assertEquals(creator.userId(), row.get("user_id"));
		assertEquals(intakeId(decided.leadId()), row.get("intake_id"));
		assertEquals(decided.asked().record(), row.get("party_id"));
	}

	/** From a third lead: the winner's evidence was cancelled, so only the answer that is corrected still names the record. */
	@Test
	void answer_creatorOfTheStoredRecord_403() throws Exception {
		TestUser creator = staff("Stored Creator", "SALES_MANAGER");
		Pair pair = decidedPair("Stored Record", SAME);
		paperOwners().cancel(pair.winnerProof(), Instant.now());
		Map<String, Object> other = ownerAnswer(pair.caseId(), pair.waitingProof(), null, OTHER);

		createdBy(pair.winnerRecord(), creator);
		assertAnswerRefused(403, "CASE_NOT_ALLOWED", creator, pair.caseId(), other);
		assertEquals(1, accessRows(pair.waiting().leadId(), DENIED));

		createdBy(pair.winnerRecord(), sale);
		jdbc.update("update landlord_parties set name_by_user_id = ?, checked_at = null where id = ?", creator.userId(),
				pair.winnerRecord());
		assertAnswerRefused(403, "CASE_NOT_ALLOWED", creator, pair.caseId(), other);
		jdbc.update("update landlord_parties set checked_at = ? where id = ?", Timestamp.from(Instant.now()), pair.winnerRecord());
		SurveyApiTestSupport.ok(answer(creator, pair.caseId(), other));
	}

	// ==================== the state of the case ====================

	@Test
	void answer_staleVersion_409() throws Exception {
		Decided decided = decided("Answer Stale", OTHER);
		Map<String, Object> body = ownerAnswer(decided.caseId(), decided.proofId(), null, SAME);
		long version = (Long) body.get("expectedVersion");

		for (long stale : List.of(version - 1, version + 1)) {
			assertAnswerRefused(409, "CONCURRENT_MODIFICATION", admin, decided.caseId(), with(body, "expectedVersion", stale));
		}
		Result answer = answer(admin, decided.caseId(), body);

		assertEquals(200, answer.status(), answer.rawBody());
		assertEquals(decided.caseId(), answer.body().path("caseId").asString(), answer.rawBody());
		assertEquals(version + 1, answer.body().path("version").asLong(), answer.rawBody());
		assertRefused(409, "CONCURRENT_MODIFICATION", answer(manager, decided.caseId(), body));
		assertRefused(404, "NOT_FOUND", answer(admin, UNKNOWN_ID, body));
	}

	private void assertNoQuestion(String caseId, String proofId, String otherProofIdOrNull) throws Exception {
		for (String value : List.of(SAME, OTHER)) {
			assertAnswerRefused(409, "INTAKE_STATE", admin, caseId, ownerAnswer(caseId, proofId, otherProofIdOrNull, value));
		}
	}

	@Test
	void answer_eachState_409() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Asked open = asked("State Open");
		assertNoQuestion(open.caseId(), proofInForce(open.leadId()), null);
		SurveyApiTestSupport.ok(decide(manager, open.caseId(), decision(open.caseId(), "DIFFERENT_ASSET", null, null)));
		assertNoQuestion(open.caseId(), proofInForce(open.leadId()), null);
		Asked closed = asked("State Closed");
		jdbc.update("update inventory_duplicate_cases set status = 'CLOSED' where id = ?", closed.caseId());
		assertNoQuestion(closed.caseId(), proofInForce(closed.leadId()), null);

		Home home = home("State Equal Home");
		Passed equal = waiting("State Equal", home.record(), 7200);
		assertNoQuestion(paper.caseDecided(intakeId(equal.leadId()), home.propertyId()), proofInForce(equal.leadId()), null);

		Passed account = ofAccount("State Accounts", owner(), true);
		assertNoQuestion(paper.caseDecided(intakeId(account.leadId()), homeOfAccount("State Accounts Home", owner()).propertyId()),
				(String) evidenceInForce(account.leadId()).get("id"), null);

		Passed winner = selectedHouse("State Unknown Winner");
		paper.waiting(intakeId(winner.leadId()), paper.record(recordPhone()));
		Passed loser = waiting("State Unknown", paper.record(recordPhone()), 7200);
		assertNoQuestion(paper.pairDecided(intakeId(loser.leadId()), intakeId(winner.leadId())), proofInForce(loser.leadId()), null);

		Passed changed = waiting("State Ended", paper.record(recordPhone()), 7200);
		String ended = proofInForce(changed.leadId());
		paper.accepted(intakeId(changed.leadId()), paper.record(recordPhone()), Instant.now().minusSeconds(60));
		String caseId = paper.caseDecided(intakeId(changed.leadId()), home("State Ended Home").propertyId());
		assertNoQuestion(caseId, ended, null);
		answered(admin, caseId, proofInForce(changed.leadId()), OTHER);
	}

	// ==================== the evidence it is about ====================

	@Test
	void answer_foreignProof_404() throws Exception {
		Decided decided = decided("Answer Foreign", OTHER);
		String neverAccepted = paperOwners().waiting(intakeId(decided.leadId()), decided.asked().record());

		for (String proofId : List.of(UNKNOWN_ID, proofInForce(decided.homeLead()), neverAccepted)) {
			assertAnswerRefused(404, "NOT_FOUND", admin, decided.caseId(), ownerAnswer(decided.caseId(), proofId, null, SAME));
		}
		for (String field : List.of("proofId", "otherProofId")) {
			for (String malformed : List.of("no id", "x".repeat(27), "ư")) {
				assertAnswerRefused(400, "VALIDATION_FAILED", admin, decided.caseId(),
						with(ownerAnswer(decided.caseId(), decided.proofId(), null, SAME), field, malformed), field);
			}
		}
	}

	private void assertMoved(String caseId, String proofId, String otherProofIdOrNull) throws Exception {
		assertAnswerRefused(409, "CONCURRENT_MODIFICATION", admin, caseId, ownerAnswer(caseId, proofId, otherProofIdOrNull, SAME));
	}

	@Test
	void answer_evidenceMoved_409() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Decided decided = decided("Answer Moved", OTHER);
		assertMoved(decided.caseId(), decided.proofId(), proofInForce(decided.homeLead()));
		String newer = paper.accepted(intakeId(decided.leadId()), decided.asked().record(), Instant.now().minusSeconds(60));
		assertMoved(decided.caseId(), decided.proofId(), null);
		paper.cancel(newer, Instant.now());
		assertMoved(decided.caseId(), newer, null);
		answered(admin, decided.caseId(), decided.proofId(), SAME);

		Pair pair = decidedPair("Answer Moved Pair", OTHER);
		assertMoved(pair.caseId(), pair.waitingProof(), null);
		assertMoved(pair.caseId(), pair.waitingProof(), pair.waitingProof());
		String correction = paper.waiting(intakeId(pair.winner().leadId()), pair.winnerRecord());
		assertMoved(pair.caseId(), pair.waitingProof(), pair.winnerProof());
		answered(admin, pair.caseId(), pair.waitingProof(), correction, SAME);
	}

	/** The page showed no owner of the winner; meanwhile the winner came back and made its home. */
	@Test
	void answer_winnerCompletedMeanwhile_409() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String phone = recordPhone();
		Passed winner = house(unique("Completed Meanwhile Winner"));
		acceptedEvidence(winner, NAME, phone);
		Passed waiting = waiting("Completed Meanwhile", paper.record(recordPhone()), 7200);
		String proofId = proofInForce(waiting.leadId());
		String caseId = paper.pairOpen(intakeId(waiting.leadId()), intakeId(winner.leadId()));
		SurveyApiTestSupport.ok(decide(manager, caseId, decision(caseId, "SAME_ASSET", intakeId(winner.leadId()), SAME)));
		paper.withdraw(proofInForce(winner.leadId()), Instant.now());
		recorded(winner.leadId(), NAME, phone);
		accepted(manager, winner.leadId());
		readyToComplete(winner);
		completed(winner.leadId());

		assertAnswerRefused(409, "CONCURRENT_MODIFICATION", admin, caseId, ownerAnswer(caseId, proofId, null, OTHER));

		answered(admin, caseId, proofId, (String) intakeRow(winner.leadId()).get("proof_id"), OTHER);
	}

	// ==================== the answer that stands ====================

	/** Whoever decided and answered is an author too; a refusal of this kind is no attempt on somebody's evidence. */
	@Test
	void answer_byItsAuthor_403() throws Exception {
		Decided decided = decided("Answer Author", OTHER);

		assertAnswerRefused(403, "CASE_NOT_ALLOWED", manager, decided.caseId(),
				ownerAnswer(decided.caseId(), decided.proofId(), null, SAME));

		assertEquals(0, accessRows(decided.leadId(), DENIED));
	}

	@Test
	void answer_corrected_byAnother() throws Exception {
		Decided decided = decided("Answer Corrected", OTHER);
		assertDisputed(decided.homeLead());

		answered(admin, decided.caseId(), decided.proofId(), SAME);

		assertNotDisputed(decided.homeLead());
		List<Map<String, Object>> stored = answersOf(decided.caseId());
		assertEquals(List.of(OTHER, SAME), stored.stream().map(row -> row.get("answer")).toList());
		Map<String, Object> second = stored.getLast();
		assertEquals(decided.proofId(), second.get("waiting_proof_id"));
		assertEquals(decided.asked().record(), second.get("waiting_party_id"));
		assertEquals(decided.asked().home().record(), second.get("other_party_id"));
		assertEquals(decided.asked().home().record(), second.get("target_party_id"));
		assertNull(second.get("waiting_user_id"));
		assertNull(second.get("other_user_id"));
		assertEquals("Called both landlords", second.get("basis"));
		assertEquals(admin.userId(), second.get("answered_by_user_id"));
		assertEquals("Compared both files", caseRow(decided.caseId()).get("basis"), "the ruling keeps its own");
	}

	@Test
	void answer_earlierAuthorAgain_ok() throws Exception {
		Decided decided = decided("Answer In Turn", OTHER);
		answered(admin, decided.caseId(), decided.proofId(), SAME);

		answered(manager, decided.caseId(), decided.proofId(), OTHER);

		assertDisputed(decided.homeLead());
		assertAnswerRefused(403, "CASE_NOT_ALLOWED", manager, decided.caseId(),
				ownerAnswer(decided.caseId(), decided.proofId(), null, SAME));
	}

	/** Nothing in force is left that the answer would end, whoever gives it again. */
	@Test
	void answer_sameAgain_409() throws Exception {
		for (String value : List.of(SAME, OTHER)) {
			Decided decided = decided("Answer Again " + value, value);
			for (TestUser caller : List.of(manager, admin)) {
				assertAnswerRefused(409, "INTAKE_STATE", caller, decided.caseId(),
						ownerAnswer(decided.caseId(), decided.proofId(), null, value));
			}
		}
	}

	/** Nobody knows the winner any more: what stands is what was said last about the waiting intake's owner. */
	@Test
	void answer_authorWhileOtherUnknown_403() throws Exception {
		Pair pair = decidedPair("Author Unknown", SAME);
		paperOwners().withdraw(pair.winnerProof(), Instant.now());

		assertAnswerRefused(403, "CASE_NOT_ALLOWED", manager, pair.caseId(),
				ownerAnswer(pair.caseId(), pair.waitingProof(), null, OTHER));
		assertAnswerRefused(409, "INTAKE_STATE", admin, pair.caseId(), ownerAnswer(pair.caseId(), pair.waitingProof(), null, SAME));

		answered(admin, pair.caseId(), pair.waitingProof(), OTHER);
		Map<String, Object> stored = answersOf(pair.caseId()).getLast();
		assertEquals(pair.winnerRecord(), stored.get("other_party_id"), "it speaks of the owner whom the first one named");
	}

	/** The winner's acceptance is cancelled and its record goes with it; the same number makes another record. */
	@Test
	void answer_otherSideRecordedAgain_firstAnswer() throws Exception {
		for (String value : List.of(SAME, OTHER)) {
			String phone = recordPhone();
			Passed winner = house(unique("Recorded Again Winner " + value));
			acceptedEvidence(winner, NAME, phone);
			String before = partyOf(winner.leadId());
			Passed waiting = waiting("Recorded Again " + value, paperOwners().record(recordPhone()), 7200);
			String proofId = proofInForce(waiting.leadId());
			String caseId = paperOwners().pairOpen(intakeId(waiting.leadId()), intakeId(winner.leadId()));
			SurveyApiTestSupport.ok(decide(manager, caseId, decision(caseId, "SAME_ASSET", intakeId(winner.leadId()), SAME)));

			paperCancelled(admin, winner.leadId());
			recorded(winner.leadId(), NAME, phone);
			accepted(admin, winner.leadId());
			assertNotEquals(before, partyOf(winner.leadId()));

			answered(manager, caseId, proofId, proofInForce(winner.leadId()), value);
			assertEquals(partyOf(winner.leadId()), answersOf(caseId).getLast().get("other_party_id"));
		}
	}

	// ==================== what it leaves alone ====================

	/** A decision may name one home only; an answer on a decided case is never refused for that. */
	@Test
	void answer_secondHome_neverRefused() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Asked first = asked("Second Home Answer");
		String proofId = proofInForce(first.leadId());
		paper.ruledSame(first.caseId(), null);
		paper.answered(first.caseId(), proofId, first.home().owner(), SAME);
		Home second = home("Second Home Answered");
		String secondCase = openCase(first.leadId(), second);
		SurveyApiTestSupport.ok(decideSame(secondCase, OTHER));
		assertDisputed(second.leadId());

		answered(admin, secondCase, proofId, SAME);

		assertNotDisputed(second.leadId());
	}

	@Test
	void answer_writesNoEventNoHistory() throws Exception {
		Decided decided = decided("Answer Quiet", OTHER);
		List<Integer> before = trail(decided);

		answered(admin, decided.caseId(), decided.proofId(), SAME);
		answered(manager, decided.caseId(), decided.proofId(), OTHER);

		assertEquals(before, trail(decided));
	}

	private List<Integer> trail(Decided decided) {
		return List.of(count("select count(*) from inventory_intake_events where intake_id = ?", intakeId(decided.leadId())),
				count("select count(*) from owner_lead_activities where lead_id = ?", decided.leadId()),
				count("select count(*) from landlord_party_history where party_id in (?, ?)", decided.asked().record(),
						decided.asked().home().record()));
	}

	/** A waiting account whose check is done is asked about as well, and an account on the home's side answers for nobody else. */
	@Test
	void answer_accountOnASide_stored() throws Exception {
		TestUser account = owner();
		Home home = home("Answer Account Home");
		Passed waiting = ofAccount("Answer Account", account, true);
		String caseId = paperOwners().caseDecided(intakeId(waiting.leadId()), home.propertyId());

		answered(admin, caseId, (String) evidenceInForce(waiting.leadId()).get("id"), OTHER);

		Map<String, Object> stored = answersOf(caseId).getFirst();
		assertEquals(account.userId(), stored.get("waiting_user_id"));
		assertEquals(home.record(), stored.get("other_party_id"));
		assertNull(stored.get("target_party_id"));
	}
}
