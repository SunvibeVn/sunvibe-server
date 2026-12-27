package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * The owners in a duplicate case (property-create paper-owner spec 7.3, PL-38), read through the API with the switch on: whom
 * each side names, what was said about them, and who may read it. Needs Docker.
 */
class CaseOwnersApiPostgresTest extends CaseAnswerApiTestBase {

	private static final String WAITS = "Lý Thị Đang Chờ";
	private static final String HOLDS = "Hồ Văn Giữ Nhà";
	private static final String OWNERS_READ = "CASE_OWNERS_READ";
	private static final String PAPER = " TITLE_CERTIFICATE 2020-05-04";

	@Override
	String phonePrefix() {
		return "0816";
	}

	private void named(String record, String fullName) {
		jdbc.update("update landlord_parties set full_name = ? where id = ?", fullName, record);
	}

	/** An open case of two landlords with names of their own; the paper of the home is another one than that of the intake. */
	private Asked askedByName(String text) throws Exception {
		Asked asked = asked(text);
		named(asked.record(), WAITS);
		named(asked.home().record(), HOLDS);
		jdbc.update("update inventory_owner_proofs set document_type = 'SALE_CONTRACT', document_date = '2019-03-02' where id = ?",
				proofInForce(asked.home().leadId()));
		return asked;
	}

	private Pair pairByName(String text) throws Exception {
		Pair pair = pair(text);
		named((String) proofRow(pair.waitingProof()).get("party_id"), WAITS);
		named(pair.winnerRecord(), HOLDS);
		return pair;
	}

	private Result read(TestUser reader, String caseId) throws Exception {
		return api.get(reader, CASES + "/" + caseId);
	}

	private JsonNode readOk(TestUser reader, String caseId) throws Exception {
		Result answer = read(reader, caseId);
		SurveyApiTestSupport.ok(answer);
		return answer.body();
	}

	// ==================== an answer in words ====================

	private static void assertFields(JsonNode node, String... names) {
		assertEquals(Set.of(names), Set.copyOf(AcquisitionApiTestSupport.fieldNames(node)));
	}

	/** Who it is and the paper, or "nobody". */
	private static String owner(JsonNode owner) {
		if (owner.isNull()) {
			return "nobody";
		}
		assertFields(owner, "kind", "fullName", "documentType", "documentDate");
		return Stream.of("kind", "fullName", "documentType", "documentDate").map(owner::path).filter(value -> !value.isNull())
				.map(JsonNode::asString).collect(Collectors.joining(" "));
	}

	private static String id(JsonNode id, String none) {
		return id.isNull() ? none : id.asString();
	}

	/** Each side: its intake or "home", the evidence or "-", whether an answer is needed, and the owner. */
	private static List<String> sides(JsonNode view) {
		List<String> sides = new ArrayList<>();
		for (JsonNode side : view.path("ownerSides")) {
			assertFields(side, "intakeId", "proofId", "answerNeeded", "owner");
			sides.add(id(side.path("intakeId"), "home") + " " + id(side.path("proofId"), "-")
					+ (side.path("answerNeeded").asBoolean() ? " needed " : " ") + owner(side.path("owner")));
		}
		return sides;
	}

	/** Each owner asked about: the evidence, the answer or "-", whether it is due and this caller may give it, and both owners. */
	private static List<String> answers(JsonNode view) {
		List<String> answers = new ArrayList<>();
		boolean anyDue = false;
		for (JsonNode answer : view.path("ownerAnswers")) {
			assertFields(answer, "proofId", "answer", "answeredAt", "due", "mayAnswer", "owner", "otherOwner");
			assertEquals(answer.path("answer").isNull(), answer.path("answeredAt").isNull(), answer.toString());
			anyDue |= answer.path("due").asBoolean();
			answers.add(answer.path("proofId").asString() + " " + id(answer.path("answer"), "-")
					+ (answer.path("due").asBoolean() ? " due" : "") + (answer.path("mayAnswer").asBoolean() ? " may" : "") + " "
					+ owner(answer.path("owner")) + " / " + owner(answer.path("otherOwner")));
		}
		assertEquals(anyDue, view.path("ownerAnswerDue").asBoolean(), view.toString());
		return answers;
	}

	private String side(String leadId, String rest) {
		return intakeId(leadId) + " " + rest;
	}

	/** Nobody is asked: the case is not decided, or its decision says that the places are two. */
	private static void assertNoAnswers(JsonNode view) {
		assertTrue(view.path("waitingIntakeId").isNull(), view.toString());
		assertEquals(List.of(), answers(view));
	}

	// ==================== what is shown ====================

	@Test
	void caseOwners_eachShape() throws Exception {
		Asked records = askedByName("Shape Records");
		String proof = proofInForce(records.leadId());
		String home = "home - PAPER " + HOLDS + " SALE_CONTRACT 2019-03-02";
		JsonNode open = readOk(manager, records.caseId());
		assertEquals(List.of(side(records.leadId(), proof + " needed PAPER " + WAITS + PAPER), home), sides(open));
		assertNoAnswers(open);
		assertFalse(open.path("candidate").path("ownerMatches").asBoolean(true));
		ruledSame(records.caseId(), OTHER);
		JsonNode decided = readOk(admin, records.caseId());
		assertEquals(intakeId(records.leadId()), decided.path("waitingIntakeId").asString());
		assertEquals(List.of(side(records.leadId(), proof + " PAPER " + WAITS + PAPER), home), sides(decided));
		assertEquals(List.of(proof + " OTHER_PERSON may PAPER " + WAITS + PAPER + " / PAPER " + HOLDS), answers(decided));
		assertEquals(time(answersOf(records.caseId()).getFirst().get("answered_at")),
				Instant.parse(decided.path("ownerAnswers").path(0).path("answeredAt").asString()));

		Asked different = asked("Shape Different");
		SurveyApiTestSupport.ok(decide(manager, different.caseId(), decision(different.caseId(), "DIFFERENT_ASSET", null, null)));
		JsonNode apart = readOk(manager, different.caseId());
		assertNoAnswers(apart);
		assertFalse(apart.path("ownerSides").path(0).path("answerNeeded").asBoolean(true), "it is decided");
	}

	@Test
	void caseOwners_withAccounts() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home accountHome = homeOfAccount("Shape Account Home", owner());
		Asked beside = askedAbout("Shape Record", accountHome);
		String proof = proofInForce(beside.leadId());
		assertEquals(List.of(side(beside.leadId(), proof + " needed PAPER Record Holder" + PAPER), "home - ACCOUNT"),
				sides(readOk(manager, beside.caseId())));
		paper.ruledSame(beside.caseId(), null);
		assertEquals(List.of(proof + " - due may PAPER Record Holder" + PAPER + " / nobody"), answers(readOk(manager, beside.caseId())));

		Passed ofAccount = ofAccount("Shape Account", owner(), true);
		String accountProof = (String) evidenceInForce(ofAccount.leadId()).get("id");
		String reverse = openCase(ofAccount.leadId(), home("Shape Record Home"));
		assertEquals(List.of(side(ofAccount.leadId(), accountProof + " needed ACCOUNT"), "home - PAPER Record Holder" + PAPER),
				sides(readOk(manager, reverse)));
		ruledSame(reverse, SAME);
		assertEquals(List.of(accountProof + " SAME_PERSON ACCOUNT / PAPER Record Holder"), answers(readOk(manager, reverse)));

		Passed another = ofAccount("Shape Two Accounts", owner(), true);
		String anotherProof = (String) evidenceInForce(another.leadId()).get("id");
		String accounts = openCase(another.leadId(), accountHome);
		assertEquals(List.of(side(another.leadId(), anotherProof + " nobody"), "home - nobody"), sides(readOk(manager, accounts)));
		paper.ruledSame(accounts, null);
		assertEquals(List.of(anotherProof + " - nobody / nobody"), answers(readOk(manager, accounts)));
	}

	/** Nobody is asked whether a landlord is themselves. */
	@Test
	void caseOwners_oneLandlordOnBothSides() throws Exception {
		Home home = home("Shape Own Home");
		Passed own = waiting("Shape Own", home.record(), 7200);
		String proof = proofInForce(own.leadId());
		String caseId = openCase(own.leadId(), home);

		JsonNode open = readOk(manager, caseId);
		assertEquals(List.of(side(own.leadId(), proof + " nobody"), "home - nobody"), sides(open));
		assertTrue(open.path("candidate").path("ownerMatches").asBoolean());

		ruledSame(caseId, null);
		assertEquals(List.of(proof + " - nobody / nobody"), answers(readOk(manager, caseId)));
		assertEquals(List.of(), ownerRows(caseId));
	}

	/** Two intakes: either one can wait for the other, and the one that went on shows the evidence that its result names. */
	@Test
	void caseOwners_ofTwoIntakes() throws Exception {
		Passed winner = house(unique("Shape Winner"));
		acceptedEvidence(winner, HOLDS, recordPhone());
		Passed waiting = waiting("Shape Loser", paperOwners().record(recordPhone()), 7200);
		String waitingProof = proofInForce(waiting.leadId());
		String winnerProof = proofInForce(winner.leadId());
		String caseId = paperOwners().pairOpen(intakeId(waiting.leadId()), intakeId(winner.leadId()));
		String waits = "PAPER Record Holder" + PAPER;
		String holds = "PAPER " + HOLDS + PAPER;

		assertEquals(List.of(side(waiting.leadId(), waitingProof + " needed " + waits),
				side(winner.leadId(), winnerProof + " needed " + holds)), sides(readOk(admin, caseId)));
		SurveyApiTestSupport.ok(decide(manager, caseId, decision(caseId, "SAME_ASSET", intakeId(winner.leadId()), OTHER)));
		List<String> decided = List.of(side(waiting.leadId(), waitingProof + " " + waits),
				side(winner.leadId(), winnerProof + " " + holds));
		assertEquals(decided, sides(readOk(admin, caseId)));
		readyToComplete(winner);
		completed(winner.leadId());

		JsonNode view = readOk(admin, caseId);
		assertEquals(decided, sides(view));
		assertEquals(List.of(waitingProof + " OTHER_PERSON may " + waits + " / PAPER " + HOLDS), answers(view));

		Pair reversed = pair("Shape Reversed");
		SurveyApiTestSupport.ok(decide(manager, reversed.caseId(), decision(reversed.caseId(), "SAME_ASSET",
				intakeId(reversed.waiting().leadId()), OTHER)));
		JsonNode other = readOk(admin, reversed.caseId());
		assertEquals(intakeId(reversed.winner().leadId()), other.path("waitingIntakeId").asString());
		assertEquals(List.of(reversed.winnerProof() + " OTHER_PERSON may " + waits + " / PAPER Record Holder"), answers(other));
	}

	/** Each state of the evidence of this side, in which nobody knows its owner. */
	private void assertUncheckedNamesNobody(Pair pair, Passed side, String record, int place) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String intake = intakeId(side.leadId());
		String waiting = paper.waiting(intake, paper.record(recordPhone()));
		assertNobody(pair, place);
		paper.refuse(waiting, "OTHER", "NOT_ASKED", manager.userId());
		assertNobody(pair, place);
		String accepted = paper.accepted(intake, record, Instant.now().minusSeconds(60));
		assertFalse(readOk(manager, pair.caseId()).path("ownerSides").path(place).path("owner").isNull());
		paper.cancel(accepted, Instant.now());
		assertNobody(pair, place);
		paper.accepted(intake, record, Instant.now().minusSeconds(60));
	}

	private void assertNobody(Pair pair, int place) throws Exception {
		JsonNode view = readOk(manager, pair.caseId());
		String side = sides(view).get(place);
		assertTrue(side.endsWith(" - nobody"), side);
		for (JsonNode each : view.path("ownerSides")) {
			assertTrue(each.path("owner").isNull(), view.toString());
			assertFalse(each.path("answerNeeded").asBoolean(true), view.toString());
		}
		assertTrue(view.path("candidate").path("ownerMatches").isNull(), view.toString());
	}

	@Test
	void caseOwners_uncheckedNamesNobody() throws Exception {
		Pair pair = pairByName("Unchecked");
		assertUncheckedNamesNobody(pair, pair.waiting(), (String) proofRow(pair.waitingProof()).get("party_id"), 0);
		assertUncheckedNamesNobody(pair, pair.winner(), pair.winnerRecord(), 1);

		Pair decided = pairByName("Unchecked Decided");
		SurveyApiTestSupport.ok(decide(manager, decided.caseId(), decision(decided.caseId(), "SAME_ASSET",
				intakeId(decided.winner().leadId()), OTHER)));
		paperOwners().cancel(decided.winnerProof(), Instant.now());
		TestUser reader = staff("Unchecked Reader", "SALES_MANAGER");

		JsonNode view = readOk(reader, decided.caseId());

		assertEquals(side(decided.winner().leadId(), "- nobody"), sides(view).get(1));
		assertEquals(List.of(decided.waitingProof() + " OTHER_PERSON may PAPER " + WAITS + PAPER + " / PAPER " + HOLDS), answers(view));
		assertEquals(Set.of(row(reader, decided.winnerRecord(), decided.winner().leadId()),
				row(reader, (String) proofRow(decided.waitingProof()).get("party_id"), decided.waiting().leadId())),
				Set.copyOf(rowsOf(reader, decided.caseId())));
	}

	/** A correction that waits for its check still names the landlord whose evidence a manager had accepted before. */
	@Test
	void caseOwners_correctionOfOneRecord_staysKnown() throws Exception {
		Pair pair = pairByName("Correction");
		String correction = paperOwners().waiting(intakeId(pair.winner().leadId()), pair.winnerRecord());

		List<String> sides = sides(readOk(manager, pair.caseId()));

		assertEquals(side(pair.waiting().leadId(), pair.waitingProof() + " needed PAPER " + WAITS + PAPER), sides.getFirst());
		assertEquals(side(pair.winner().leadId(), correction + " PAPER " + HOLDS + PAPER), sides.getLast());
		assertDecisionRefused(400, "OWNER_ANSWER_REQUIRED", manager, pair.caseId(),
				decision(pair.caseId(), "SAME_ASSET", intakeId(pair.winner().leadId()), null), "ownerAnswer");

		Pair mirrored = pairByName("Correction Mirrored");
		String own = paperOwners().waiting(intakeId(mirrored.waiting().leadId()),
				(String) proofRow(mirrored.waitingProof()).get("party_id"));
		assertEquals(List.of(side(mirrored.waiting().leadId(), own + " PAPER " + WAITS + PAPER),
				side(mirrored.winner().leadId(), mirrored.winnerProof() + " needed PAPER " + HOLDS + PAPER)),
				sides(readOk(manager, mirrored.caseId())), "only the other side would wait with a question");
		assertDecisionRefused(400, "OWNER_ANSWER_REQUIRED", manager, mirrored.caseId(),
				decision(mirrored.caseId(), "SAME_ASSET", intakeId(mirrored.waiting().leadId()), null), "ownerAnswer");
	}

	/** The landlord stays in the answers, and the side names nobody until there is evidence again. */
	@Test
	void caseOwners_afterTheEvidenceEnded() throws Exception {
		Asked asked = askedByName("Evidence Ended");
		String proof = proofInForce(asked.leadId());
		ruledSame(asked.caseId(), SAME);
		TestUser reader = staff("Ended Reader", "SALES_MANAGER");

		JsonNode view = readOk(reader, asked.caseId());

		assertEquals(side(asked.leadId(), "- nobody"), sides(view).getFirst());
		assertEquals(List.of(proof + " SAME_PERSON may PAPER " + WAITS + PAPER + " / PAPER " + HOLDS), answers(view));
		assertEquals(Set.of(row(reader, asked.record(), asked.leadId()), row(reader, asked.home().record(), asked.home().leadId())),
				Set.copyOf(rowsOf(reader, asked.caseId())));
	}

	// ==================== who reads it ====================

	/** What every reader sees, and no name: neither in the fields nor anywhere else in the answer. */
	private void assertNamesNobody(TestUser reader, String caseId, String... hidden) throws Exception {
		List<Map<String, Object>> before = rowsOf(reader, caseId);
		Result answer = read(reader, caseId);
		SurveyApiTestSupport.ok(answer);
		assertFalse(answer.body().path("ownerSides").isEmpty(), answer.rawBody());
		for (JsonNode side : answer.body().path("ownerSides")) {
			assertTrue(side.path("owner").isNull(), answer.rawBody());
		}
		for (JsonNode about : answer.body().path("ownerAnswers")) {
			assertTrue(about.path("owner").isNull() && about.path("otherOwner").isNull(), answer.rawBody());
			assertFalse(about.path("mayAnswer").asBoolean(true), answer.rawBody());
		}
		for (String text : hidden) {
			assertFalse(answer.rawBody().contains(text), answer.rawBody());
		}
		assertEquals(before, rowsOf(reader, caseId));
	}

	private interface Part {
		void of(TestUser user) throws Exception;
	}

	@Test
	void caseOwners_onlyForWhoMayAnswer() throws Exception {
		Asked asked = askedByName("Readers");
		String proof = proofInForce(asked.leadId());
		String homeRecord = asked.home().record();
		Map<String, TestUser> excluded = new LinkedHashMap<>();
		Map<String, Part> parts = new LinkedHashMap<>();
		parts.put("recorded the evidence that waits", user -> recordedBy(proof, user));
		parts.put("recorded the evidence of the home", user -> recordedBy(proofInForce(asked.home().leadId()), user));
		parts.put("created the record of the home", user -> createdBy(homeRecord, user));
		parts.put("typed the number of the home's landlord", user -> jdbc.update(
				"update landlord_parties set phone_by_user_id = ?, checked_at = null where id = ?", user.userId(), homeRecord));
		for (Map.Entry<String, Part> part : parts.entrySet()) {
			TestUser user = staff("Reader " + (excluded.size() + 1), "SALES_MANAGER");
			part.getValue().of(user);
			excluded.put(part.getKey(), user);
		}
		excluded.put("leads the team", staff("Reader Leader", "SALE_LEADER"));

		for (TestUser reader : excluded.values()) {
			assertNamesNobody(reader, asked.caseId(), WAITS, HOLDS, "TITLE_CERTIFICATE", "SALE_CONTRACT");
		}
		assertTrue(sides(readOk(manager, asked.caseId())).getFirst().contains(WAITS));
		for (String answer : List.of(OTHER, SAME)) {
			if (answersOf(asked.caseId()).isEmpty()) {
				ruledSame(asked.caseId(), answer);
			} else {
				answered(admin, asked.caseId(), proof, answer);
			}
			for (TestUser reader : excluded.values()) {
				assertNamesNobody(reader, asked.caseId(), WAITS, HOLDS, "TITLE_CERTIFICATE", "SALE_CONTRACT");
				assertEquals(answer, read(reader, asked.caseId()).body().path("ownerAnswers").path(0).path("answer").asString());
			}
		}
		String said = " PAPER " + WAITS + PAPER + " / PAPER " + HOLDS;
		assertEquals(List.of(proof + " SAME_PERSON" + said), answers(readOk(admin, asked.caseId())), "its author does not correct it");
		assertEquals(List.of(proof + " SAME_PERSON may" + said), answers(readOk(manager, asked.caseId())), "an earlier one does");
	}

	@Test
	void caseOwners_repeatDue_authorMayAnswer() throws Exception {
		Asked asked = asked("Repeat");
		String owner = " PAPER Record Holder" + PAPER;
		ruledSame(asked.caseId(), SAME);
		String again = acceptedNow(asked.leadId(), asked.record());

		assertEquals(List.of(again + " SAME_PERSON due may" + owner + " / PAPER Record Holder"),
				answers(readOk(manager, asked.caseId())));
		answered(manager, asked.caseId(), again, SAME);
		assertEquals(List.of(again + " SAME_PERSON" + owner + " / PAPER Record Holder"), answers(readOk(manager, asked.caseId())));
	}

	/** An intake is bound to one home; the other pair is asked about the record of that home, which the evidence names now. */
	@Test
	void caseOwners_secondPair_askedAboutTheFirstRecord() throws Exception {
		Asked first = asked("Second Pair");
		String own = proofInForce(first.leadId());
		String second = openCase(first.leadId(), home("Second Pair Other Home"));
		String owner = " PAPER Record Holder" + PAPER;
		ruledSame(second, OTHER);
		ruledSame(first.caseId(), SAME);
		String bound = acceptedNow(first.leadId(), first.home().record());

		assertEquals(Set.of(own + " OTHER_PERSON may" + owner + " / PAPER Record Holder", bound + " - due may" + owner + " / nobody"),
				Set.copyOf(answers(readOk(admin, second))));
		assertEquals(Set.of(own + " SAME_PERSON may" + owner + " / PAPER Record Holder", bound + " -" + owner + " / nobody"),
				Set.copyOf(answers(readOk(admin, first.caseId()))));
		assertEquals(Set.of(first.record(), first.home().record()), rowsOf(admin, first.caseId()).stream()
				.map(row -> row.get("party_id")).collect(Collectors.toSet()));
		assertEquals(2, rowsOf(admin, first.caseId()).size(), "the record on both sides has one row");
	}

	// ==================== in which state of the case ====================

	/** Nobody can say anything about the owners now, so nobody reads them; whether they match is no name. */
	private void assertNothingIsAsked(TestUser reader, String caseId) throws Exception {
		assertNamesNobody(reader, caseId, WAITS, HOLDS, "TITLE_CERTIFICATE", "SALE_CONTRACT");
		for (JsonNode side : readOk(reader, caseId).path("ownerSides")) {
			assertFalse(side.path("answerNeeded").asBoolean(true), side.toString());
		}
	}

	private void assertOwnersDiffer(String caseId) throws Exception {
		assertFalse(readOk(manager, caseId).path("candidate").path("ownerMatches").asBoolean(true));
	}

	@Test
	void caseOwners_openWithAnUnknownOwner_namesNobody() throws Exception {
		Asked asked = askedByName("State Unknown");
		assertTrue(sides(readOk(manager, asked.caseId())).getLast().contains(HOLDS));

		paperOwners().cancel(proofInForce(asked.leadId()), Instant.now());

		assertNothingIsAsked(manager, asked.caseId());
	}

	/** Open in its row only: it takes no decision any more, because a side is over or has its result. */
	@Test
	void caseOwners_openButOver_namesNobody() throws Exception {
		Pair pair = pairByName("State Over");
		close(pair.winner().leadId());
		Home home = home("State Over Home");
		named(home.record(), HOLDS);
		String record = paperOwners().record(recordPhone());
		named(record, WAITS);
		Passed waiting = waiting("State Over Waiting", record, 7200);
		String completed = paperOwners().pairOpen(intakeId(waiting.leadId()), intakeId(home.leadId()));

		assertNothingIsAsked(manager, pair.caseId());
		assertNothingIsAsked(manager, completed);
		assertDecisionRefused(409, "INTAKE_STATE", manager, completed,
				decision(completed, "SAME_ASSET", intakeId(home.leadId()), OTHER));
	}

	@Test
	void caseOwners_closed_namesNobody() throws Exception {
		Asked asked = askedByName("State Closed");
		jdbc.update("update inventory_duplicate_cases set status = 'CLOSED' where id = ?", asked.caseId());

		assertNothingIsAsked(manager, asked.caseId());
		assertOwnersDiffer(asked.caseId());
	}

	@Test
	void caseOwners_differentAsset_namesNobody() throws Exception {
		Asked asked = askedByName("State Different");

		Result decision = decide(manager, asked.caseId(), decision(asked.caseId(), "DIFFERENT_ASSET", null, null));

		SurveyApiTestSupport.ok(decision);
		assertFalse(decision.rawBody().contains(WAITS) || decision.rawBody().contains(HOLDS), decision.rawBody());
		assertEquals(List.of(), ownerRows(asked.caseId()));
		assertNothingIsAsked(manager, asked.caseId());
		assertNothingIsAsked(admin, asked.caseId());
		assertOwnersDiffer(asked.caseId());
	}

	/** Ruled to be one home, and no answer can be given: the winner is gone, or the evidence spoken of was cancelled. */
	@Test
	void caseOwners_decidedWithoutAQuestion_namesNobody() throws Exception {
		Pair pair = pairByName("State Winner Gone");
		paperOwners().ruledSame(pair.caseId(), intakeId(pair.winner().leadId()));
		assertTrue(answers(readOk(manager, pair.caseId())).getFirst().contains(" due may PAPER " + WAITS));
		close(pair.winner().leadId());
		assertNothingIsAsked(manager, pair.caseId());
		assertEquals("Checked both files", readOk(manager, pair.caseId()).path("basis").asString(), "no answer is stored with it");

		Asked asked = askedByName("State Cancelled");
		String proof = proofInForce(asked.leadId());
		ruledSame(asked.caseId(), OTHER);
		assertEquals("Compared both files", readOk(manager, asked.caseId()).path("basis").asString());
		paperOwners().cancel(proof, Instant.now());
		for (TestUser reader : List.of(manager, admin)) {
			assertNothingIsAsked(reader, asked.caseId());
			JsonNode view = readOk(reader, asked.caseId());
			assertTrue(view.has("basis") && view.path("basis").isNull(), view.toString());
		}
	}

	/** Somebody else can correct the answer that stands, so whoever gave it still reads about whom, and what they noted. */
	@Test
	void caseOwners_answered_alsoForItsAuthor() throws Exception {
		Asked asked = askedByName("State Author");
		String proof = proofInForce(asked.leadId());
		String said = " PAPER " + WAITS + PAPER + " / PAPER " + HOLDS;

		Result decision = decideSame(asked.caseId(), OTHER);

		SurveyApiTestSupport.ok(decision);
		for (JsonNode view : List.of(decision.body(), readOk(manager, asked.caseId()))) {
			assertEquals(List.of(proof + " OTHER_PERSON" + said), answers(view));
			assertEquals("Compared both files", view.path("basis").asString());
		}
		assertEquals(4, rowsOf(manager, asked.caseId()).size());

		Result answer = answer(admin, asked.caseId(), ownerAnswer(asked.caseId(), proof, null, SAME));

		SurveyApiTestSupport.ok(answer);
		for (JsonNode view : List.of(answer.body(), readOk(admin, asked.caseId()))) {
			assertEquals(List.of(proof + " SAME_PERSON" + said), answers(view));
		}
		assertEquals(4, rowsOf(admin, asked.caseId()).size());
	}

	// ==================== the basis ====================

	@Test
	void caseBasis_onlyForWhoMayAnswer() throws Exception {
		String basis = "Called " + WAITS + " and compared both files";
		TestUser teamLeader = staff("Basis Leader", "SALE_LEADER");
		Asked asked = asked("Basis");
		TestUser creator = staff("Basis Creator", "SALES_MANAGER");
		createdBy(asked.home().record(), creator);
		Result decision = decide(manager, asked.caseId(), with(decision(asked.caseId(), "SAME_ASSET", null, OTHER), "basis", basis));
		SurveyApiTestSupport.ok(decision);
		assertEquals(basis, decision.body().path("basis").asString(), decision.rawBody());

		for (TestUser reader : List.of(teamLeader, creator)) {
			Result answer = read(reader, asked.caseId());
			assertTrue(answer.body().has("basis") && answer.body().path("basis").isNull(), answer.rawBody());
			assertFalse(answer.rawBody().contains(WAITS), answer.rawBody());
		}
		for (TestUser reader : List.of(manager, admin)) {
			assertEquals(basis, readOk(reader, asked.caseId()).path("basis").asString());
		}

		Asked different = asked("Basis Different");
		SurveyApiTestSupport.ok(decide(teamLeader, different.caseId(), decision(different.caseId(), "DIFFERENT_ASSET", null, null)));
		assertEquals("Compared both files", readOk(teamLeader, different.caseId()).path("basis").asString());
		Passed account = ofAccount("Basis Account", owner(), true);
		String accounts = openCase(account.leadId(), homeOfAccount("Basis Account Home", owner()));
		SurveyApiTestSupport.ok(decide(teamLeader, accounts, decision(accounts, "SAME_ASSET", null, null)));
		assertEquals("Compared both files", readOk(teamLeader, accounts).path("basis").asString());
	}

	/** What a manager noted with an answer of their own: people write names there. */
	@Test
	void answer_basisIsNowhere() throws Exception {
		String note = "Spoke with " + HOLDS + " today";
		Asked asked = asked("Note");
		String proof = proofInForce(asked.leadId());
		ruledSame(asked.caseId(), OTHER);

		Result answer = answer(admin, asked.caseId(), with(ownerAnswer(asked.caseId(), proof, null, SAME), "basis", note));

		SurveyApiTestSupport.ok(answer);
		assertEquals(note, answersOf(asked.caseId()).getLast().get("basis"));
		List<Result> answers = new ArrayList<>(List.of(answer, api.get(sale, base(asked.leadId())), landlord(sale, asked.leadId())));
		for (TestUser reader : List.of(admin, manager, staff("Note Leader", "SALE_LEADER"))) {
			answers.add(read(reader, asked.caseId()));
			answers.add(api.get(reader, CASES + "?status=DECIDED&size=50"));
		}
		for (Result each : answers) {
			SurveyApiTestSupport.ok(each);
			assertFalse(each.rawBody().contains(HOLDS), each.rawBody());
		}
		assertEquals("Compared both files", readOk(manager, asked.caseId()).path("basis").asString());
	}

	// ==================== the access log ====================

	/** Whose name was read: the reader, the record, and the lead and the intake of the side that it belongs to. */
	private Map<String, Object> row(TestUser reader, String record, String leadId) {
		return Map.of("user_id", reader.userId(), "party_id", record, "lead_id", leadId, "intake_id", intakeId(leadId));
	}

	private List<Map<String, Object>> ownerRows(String caseId) {
		return jdbc.queryForList("select user_id, party_id, lead_id, intake_id from inventory_access_logs where case_id = ?"
				+ " and action = ? order by id", caseId, OWNERS_READ);
	}

	private List<Map<String, Object>> rowsOf(TestUser reader, String caseId) {
		return ownerRows(caseId).stream().filter(row -> reader.userId().equals(row.get("user_id"))).toList();
	}

	@Test
	void caseOwners_oneRowPerRecord() throws Exception {
		Asked asked = asked("Row Records");
		String proof = proofInForce(asked.leadId());
		Set<Map<String, Object>> both = Set.of(row(manager, asked.record(), asked.leadId()),
				row(manager, asked.home().record(), asked.home().leadId()));
		readOk(manager, asked.caseId());
		assertEquals(2, ownerRows(asked.caseId()).size());
		assertEquals(both, Set.copyOf(ownerRows(asked.caseId())));

		ruledSame(asked.caseId(), OTHER);
		assertEquals(4, ownerRows(asked.caseId()).size(), "a decision answers with the names");
		assertEquals(both, Set.copyOf(ownerRows(asked.caseId())));
		answered(admin, asked.caseId(), proof, SAME);
		assertEquals(6, ownerRows(asked.caseId()).size(), "and so does an answer");
		assertRefused(409, "INTAKE_STATE", answer(admin, asked.caseId(), ownerAnswer(asked.caseId(), proof, null, SAME)));
		SurveyApiTestSupport.ok(api.get(admin, CASES + "?status=DECIDED&size=50"));
		assertEquals(6, ownerRows(asked.caseId()).size(), "a refused command and the list name nobody");

		Passed account = ofAccount("Row Account", owner(), true);
		String accounts = openCase(account.leadId(), homeOfAccount("Row Account Home", owner()));
		readOk(manager, accounts);
		assertEquals(List.of(), ownerRows(accounts));
		assertEquals(1, jdbc.queryForObject("select count(*) from inventory_access_logs where case_id = ? and action = 'CASE_READ'",
				Integer.class, accounts));
	}

	/** An unexpected failure answers its fixed code, without a name. */
	@Test
	void caseOwners_logFails_noNames() throws Exception {
		Asked asked = askedByName("Row Fails");
		String proof = proofInForce(asked.leadId());
		List<Result> refused = new ArrayList<>();

		whileLogFails(OWNERS_READ, () -> {
			refused.add(read(manager, asked.caseId()));
			return refused.add(assertDecisionRefused(500, "INTERNAL_ERROR", manager, asked.caseId(),
					decision(asked.caseId(), "SAME_ASSET", null, OTHER)));
		});
		ruledSame(asked.caseId(), OTHER);
		whileLogFails(OWNERS_READ, () -> refused.add(assertAnswerRefused(500, "INTERNAL_ERROR", admin, asked.caseId(),
				ownerAnswer(asked.caseId(), proof, null, SAME))));

		assertEquals(3, refused.size());
		for (Result answer : refused) {
			assertEquals(500, answer.status(), answer.rawBody());
			assertFalse(answer.rawBody().contains(WAITS) || answer.rawBody().contains(HOLDS), answer.rawBody());
		}
		assertEquals(0, jdbc.queryForObject("select count(*) from inventory_access_logs where case_id = ? and action = 'CASE_READ'",
				Integer.class, asked.caseId()), "a read that names nobody is no read");
	}
}
