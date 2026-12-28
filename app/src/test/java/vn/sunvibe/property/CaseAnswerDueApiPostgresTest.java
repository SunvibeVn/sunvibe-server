package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * The decided cases that wait for a manager's answer about their owners (property-create paper-owner spec 7.3, PL-39), read
 * through the API with the switch on. Other classes leave cases behind, so a test looks for its own. Needs Docker.
 */
class CaseAnswerDueApiPostgresTest extends CaseAnswerApiTestBase {

	/** Apart from everything that any other test stored. */
	private static final Instant LONG_AGO = Instant.parse("2001-01-01T00:00:00Z");

	@Autowired
	private DuplicateCaseDomainRepository cases;

	@Override
	String phonePrefix() {
		return "0815";
	}

	private static Instant day(int number) {
		return LONG_AGO.plusSeconds(number * 86_400L);
	}

	private void decidedAt(String caseId, Instant at) {
		jdbc.update("update inventory_duplicate_cases set decided_at = ? where id = ?", Timestamp.from(at), caseId);
	}

	private void acceptedAt(String proofId, Instant at) {
		jdbc.update("update inventory_owner_proofs set owner_check_at = ? where id = ?", Timestamp.from(at), proofId);
	}

	/** Every item that this reader gets, page after page. */
	private List<JsonNode> items(TestUser reader, String query) throws Exception {
		List<JsonNode> items = new ArrayList<>();
		for (int page = 0; ; page++) {
			Result answer = api.get(reader, CASES + "?" + query + "&size=50&page=" + page);
			SurveyApiTestSupport.ok(answer);
			if (answer.body().path("items").isEmpty()) {
				assertEquals(items.size(), answer.body().path("totalElements").asInt());
				return items;
			}
			answer.body().path("items").forEach(items::add);
		}
	}

	/** Those of these cases that this reader gets, in the order of the list. */
	private List<String> due(TestUser reader, Collection<String> asked) throws Exception {
		List<String> due = new ArrayList<>();
		for (JsonNode item : items(reader, "status=ANSWER_DUE")) {
			assertTrue(item.path("ownerAnswerDue").asBoolean(), item.toString());
			due.add(item.path("caseId").asString());
		}
		return due.stream().filter(asked::contains).toList();
	}

	private List<String> candidates(int limit) {
		LocalDate today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
		return cases.findAnswerDueCandidates(today, limit).stream().map(DuplicateCase::getId).toList();
	}

	// ==================== the rule ====================

	/** Decided cases by what they are; whether each one waits for an answer is written beside it. */
	private final class Arranged {

		private final Map<String, String> due = new LinkedHashMap<>();
		private final Map<String, String> notDue = new LinkedHashMap<>();

		private void due(String what, String caseId) {
			due.put(caseId, what);
		}

		private void notDue(String what, String caseId) {
			notDue.put(caseId, what);
		}
	}

	private String caseOn(Passed waiting, Home home) {
		return paperOwners().caseDecided(intakeId(waiting.leadId()), home.propertyId());
	}

	private Passed ofRecord(String text) throws Exception {
		return waiting("Due " + text, paperOwners().record(recordPhone()), 7200);
	}

	/** Which owners meet, with accepted evidence and no answer. */
	private void arrangeOwners(Arranged all, Home home, Home accountHome) throws Exception {
		all.due("two records", caseOn(ofRecord("Records"), home));
		all.due("a record on the home of an account", caseOn(ofRecord("Record Account"), accountHome));
		all.due("an account on the home of a record", caseOn(ofAccount("Due Account Record", owner(), true), home));
		all.notDue("two accounts", caseOn(ofAccount("Due Accounts", owner(), true), accountHome));
		all.notDue("one record", caseOn(waiting("Due One Record", home.record(), 7200), home));
		all.notDue("an account that nobody checked", caseOn(ofAccount("Due Unchecked", owner(), false), home));
		Home unknown = home("Due Unknown Home");
		String unknownCase = caseOn(ofRecord("Unknown"), unknown);
		jdbc.update("delete from property_ownerships where property_id = ? and relation_type = 'OWNER'", unknown.propertyId());
		all.notDue("a home whose owner nobody knows", unknownCase);
		Home twice = home("Due Two Rows Home");
		jdbc.update("insert into property_ownerships (id, property_id, party_id, relation_type, verification_state, valid_from,"
				+ " created_at) select ?, property_id, party_id, relation_type, verification_state, valid_from - 1, created_at"
				+ " from property_ownerships where property_id = ? and relation_type = 'OWNER'", ids.generateId(), twice.propertyId());
		all.notDue("a home that names its record in two rows, so nobody knows its owner", caseOn(ofRecord("Two Rows"), twice));
	}

	/** What became of the evidence before and after the decision, without any answer. */
	private void arrangeEvidence(Arranged all, Home home) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed later = selectedHouse("Due Accepted Later");
		paper.waiting(intakeId(later.leadId()), paper.record(recordPhone()));
		String laterCase = caseOn(later, home);
		acceptedNow(later.leadId(), paper.record(recordPhone()));
		acceptedAt(proofInForce(later.leadId()), Instant.now());
		all.due("evidence accepted after the decision", laterCase);
		Passed never = selectedHouse("Due Never Accepted");
		paper.waiting(intakeId(never.leadId()), paper.record(recordPhone()));
		all.notDue("evidence that waits for its check", caseOn(never, home));

		Passed same = ofRecord("Ended At The Time");
		String sameCase = caseOn(same, home);
		String ended = proofInForce(same.leadId());
		Instant ruled = time(caseRow(sameCase).get("decided_at"));
		paper.correct(ended, ruled);
		all.due("evidence that ended at the very time of the decision", sameCase);
		Passed before = ofRecord("Ended Before");
		String beforeCase = caseOn(before, home);
		paper.correct(proofInForce(before.leadId()), time(caseRow(beforeCase).get("decided_at")).minusNanos(1000));
		all.notDue("evidence that ended before the decision", beforeCase);
		Passed withdrawn = ofRecord("Withdrawn");
		String withdrawnCase = caseOn(withdrawn, home);
		paper.withdraw(proofInForce(withdrawn.leadId()), Instant.now());
		all.due("evidence that was withdrawn later", withdrawnCase);
		Passed cancelled = ofRecord("Cancelled");
		String cancelledCase = caseOn(cancelled, home);
		paper.cancel(proofInForce(cancelled.leadId()), Instant.now());
		all.notDue("an acceptance that was cancelled", cancelledCase);
	}

	private void arrangeAnswers(Arranged all, Home home, Home accountHome) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed other = ofRecord("Other");
		String otherCase = caseOn(other, home);
		paper.answered(otherCase, proofInForce(other.leadId()), home.owner(), OTHER);
		all.notDue("answered with another person", otherCase);
		Passed same = ofRecord("Same");
		String sameProof = proofInForce(same.leadId());
		String sameCase = caseOn(same, home);
		paper.answered(sameCase, sameProof, home.owner(), SAME);
		paper.correct(sameProof, Instant.now());
		all.notDue("answered with the same person, the evidence over", sameCase);
		Passed repeat = ofRecord("Repeat");
		String repeatCase = caseOn(repeat, home);
		paper.answered(repeatCase, proofInForce(repeat.leadId()), home.owner(), SAME);
		acceptedNow(repeat.leadId(), partyOf(repeat.leadId()));
		all.due("the same person, and new evidence of them is in force", repeatCase);
		Passed moved = fixture.parts(leader, sale, "WHOLE_BUILDING", unique("Due Other Rooms"), "P101", "P102");
		String mover = paper.record(recordPhone());
		selected(moved.leadId(), moved.spaceIds().subList(0, 1));
		String movedProof = paper.accepted(intakeId(moved.leadId()), mover, Instant.now().minusSeconds(7200));
		String movedCase = caseOn(moved, home);
		paper.answered(movedCase, movedProof, home.owner(), SAME);
		selected(moved.leadId(), moved.spaceIds().subList(1, 2));
		acceptedNow(moved.leadId(), mover);
		all.notDue("the same person, and new evidence of them for other rooms", movedCase);
		Passed corrected = ofRecord("Corrected");
		String correctedCase = caseOn(corrected, home);
		paper.answered(correctedCase, proofInForce(corrected.leadId()), home.owner(), SAME);
		paper.answered(correctedCase, proofInForce(corrected.leadId()), home.owner(), OTHER);
		all.notDue("the same person, corrected, the evidence still in force", correctedCase);
		Passed account = ofRecord("Same Account");
		String accountCase = caseOn(account, accountHome);
		paper.answered(accountCase, proofInForce(account.leadId()), ownerOf(accountHome), SAME);
		all.notDue("the same person as an account", accountCase);

		Passed changed = ofRecord("Changed");
		String changedCase = caseOn(changed, home);
		paper.answered(changedCase, proofInForce(changed.leadId()), home.owner(), OTHER);
		acceptedNow(changed.leadId(), paper.record(recordPhone()));
		all.due("answered, and another landlord by now", changedCase);
		Passed again = ofRecord("Accepted Again");
		String record = partyOf(again.leadId());
		String first = proofInForce(again.leadId());
		String againCase = caseOn(again, home);
		paper.answered(againCase, first, home.owner(), OTHER);
		paper.cancel(first, Instant.now());
		acceptedNow(again.leadId(), record);
		all.due("an answer whose evidence was cancelled", againCase);
	}

	/** The other side is an intake: open with each kind of evidence, gone, or completed. */
	private void arrangePairs(Arranged all) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Pair open = pair("Due Pair");
		all.due("an open intake of another record", ruledFor(open, open.winner()));
		Pair answered = pair("Due Pair Answered");
		String answeredCase = ruledFor(answered, answered.winner());
		paper.answered(answeredCase, answered.waitingProof(), OwnerRef.party(answered.winnerRecord()), OTHER);
		all.notDue("the same, answered", answeredCase);
		Pair recorded = pair("Due Pair Recorded");
		String recordedCase = ruledFor(recorded, recorded.winner());
		paper.answered(recordedCase, recorded.waitingProof(), OwnerRef.party(recorded.winnerRecord()), OTHER);
		acceptedNow(recorded.winner().leadId(), paper.record(recordPhone()));
		all.due("answered, and the other side has another landlord by now", recordedCase);
		Pair correction = pair("Due Pair Correction");
		String correctionCase = ruledFor(correction, correction.winner());
		paper.waiting(intakeId(correction.winner().leadId()), correction.winnerRecord());
		all.due("a correction of the other side's evidence waits for its check", correctionCase);
		Pair unknown = pair("Due Pair Unknown");
		String unknownCase = ruledFor(unknown, unknown.winner());
		paper.waiting(intakeId(unknown.winner().leadId()), paper.record(recordPhone()));
		all.notDue("the other side's new landlord is not known yet", unknownCase);
		Pair gone = pair("Due Pair Gone");
		String goneCase = ruledFor(gone, gone.winner());
		paper.withdraw(gone.winnerProof(), Instant.now());
		all.notDue("the other side withdrew", goneCase);
		Pair reversed = pair("Due Pair Reversed");
		all.due("the intake of the case goes on and the other one waits", ruledFor(reversed, reversed.waiting()));

		Passed winner = house(unique("Due Completed Winner"));
		acceptedEvidence(winner, "Trần Thị Hoàn Tất", recordPhone());
		Passed waiting = ofRecord("Completed");
		String completedCase = paper.pairDecided(intakeId(waiting.leadId()), intakeId(winner.leadId()));
		readyToComplete(winner);
		completed(winner.leadId());
		all.due("the home that the other side was completed on", completedCase);
	}

	private String ruledFor(Pair pair, Passed goesOn) {
		paperOwners().ruledSame(pair.caseId(), intakeId(goesOn.leadId()));
		return pair.caseId();
	}

	@Test
	void answerDue_matchesTheRule() throws Exception {
		Arranged all = new Arranged();
		Home home = home("Due Home");
		Home accountHome = homeOfAccount("Due Account Home", owner());
		arrangeOwners(all, home, accountHome);
		arrangeEvidence(all, home);
		arrangeAnswers(all, home, accountHome);
		arrangePairs(all);
		Passed apart = ofRecord("Different");
		String different = caseOn(apart, home);
		jdbc.update("update inventory_duplicate_cases set outcome = 'DIFFERENT_ASSET' where id = ?", different);
		all.notDue("two places", different);
		all.notDue("nobody ruled yet", asked("Due Open").caseId());
		assertTrue(all.due.size() + all.notDue.size() >= 24);

		List<String> listed = due(manager, union(all));

		assertEquals(List.copyOf(all.due.values()), all.due.keySet().stream().filter(listed::contains).map(all.due::get).toList());
		assertEquals(List.of(), all.notDue.keySet().stream().filter(listed::contains).map(all.notDue::get).toList());
		List<String> candidates = candidates(10_000);
		assertEquals(List.of(), all.due.keySet().stream().filter(id -> !candidates.contains(id)).map(all.due::get).toList());
	}

	private static List<String> union(Arranged all) {
		List<String> ids = new ArrayList<>(all.due.keySet());
		ids.addAll(all.notDue.keySet());
		return ids;
	}

	private OwnerRef ownerOf(Home home) {
		return home.record() != null ? home.owner()
				: OwnerRef.user(jdbc.queryForObject("select owner_id from properties where id = ?", String.class, home.propertyId()));
	}

	/** The evidence names the landlord of the first home by now, and nobody said yet whether they are the one of the second. */
	@Test
	void answerDue_secondPair_askedAboutTheFirstRecord() throws Exception {
		Asked first = asked("Due Second Pair");
		String second = openCase(first.leadId(), home("Due Second Home"));
		ruledSame(second, OTHER);
		ruledSame(first.caseId(), SAME);
		List<String> both = List.of(first.caseId(), second);
		assertEquals(List.of(), due(admin, both));

		String bound = acceptedNow(first.leadId(), first.home().record());

		assertEquals(List.of(second), due(admin, both));
		answered(admin, second, bound, OTHER);
		assertEquals(List.of(), due(admin, both));
	}

	/** One candidate is asked for, and older cases that nobody has to answer do not take its place. */
	@Test
	void answerDue_finishedCasesTakeNoPlace() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home home = home("Place Home");
		Home accountHome = homeOfAccount("Place Account Home", owner());
		Map<String, Passed> finished = new LinkedHashMap<>();
		Passed accounts = ofAccount("Place Accounts", owner(), true);
		finished.put(caseOn(accounts, accountHome), accounts);
		Passed own = waiting("Place Own", home.record(), 7200);
		finished.put(caseOn(own, home), own);
		Home unknown = home("Place Unknown Home");
		Passed ofUnknown = ofRecord("Place Unknown");
		finished.put(caseOn(ofUnknown, unknown), ofUnknown);
		jdbc.update("delete from property_ownerships where property_id = ? and relation_type = 'OWNER'", unknown.propertyId());
		Passed beside = ofRecord("Place Account");
		String besideCase = caseOn(beside, accountHome);
		paper.answered(besideCase, proofInForce(beside.leadId()), ownerOf(accountHome), SAME);
		finished.put(besideCase, beside);
		Passed answered = ofRecord("Place Answered");
		String answeredCase = caseOn(answered, home);
		paper.answered(answeredCase, proofInForce(answered.leadId()), home.owner(), OTHER);
		finished.put(answeredCase, answered);
		Passed elsewhere = house(unique("Place Elsewhere"));
		acceptedEvidence(elsewhere, "Lê Thị Nơi Khác", recordPhone());
		readyToComplete(elsewhere);
		completed(elsewhere.leadId());
		String elsewhereCase = caseOn(elsewhere, home);
		paper.answered(elsewhereCase, proofInForce(elsewhere.leadId()), home.owner(), SAME);
		finished.put(elsewhereCase, elsewhere);
		int number = 0;
		for (Map.Entry<String, Passed> each : finished.entrySet()) {
			decidedAt(each.getKey(), day(++number));
			acceptedAt((String) evidenceInForce(each.getValue().leadId()).get("id"), day(number));
		}
		Passed waits = ofRecord("Place Due");
		String dueCase = caseOn(waits, home);
		decidedAt(dueCase, day(20));
		acceptedAt(proofInForce(waits.leadId()), day(19));

		List<String> first = candidates(1);
		decidedAt(dueCase, Instant.now());
		assertEquals(List.of(dueCase), first);
	}

	// ==================== the list ====================

	/** A case that waits since this day: decided then, on evidence that was accepted before. */
	private String dueSince(String text, Home home, int day) throws Exception {
		Passed waiting = ofRecord(text);
		String caseId = caseOn(waiting, home);
		decidedAt(caseId, day(day));
		acceptedAt(proofInForce(waiting.leadId()), day(day - 1));
		return caseId;
	}

	@Test
	void answerDue_longestWaitingFirst() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home home = home("Order Home");
		String decision = dueSince("Order Decision", home, 105);
		String sameDay = dueSince("Order Same Day", home, 105);
		Passed later = ofRecord("Order Acceptance");
		String acceptance = caseOn(later, home);
		decidedAt(acceptance, day(101));
		acceptedAt(proofInForce(later.leadId()), day(104));
		Passed repeated = ofRecord("Order Repeat");
		String repeat = caseOn(repeated, home);
		decidedAt(repeat, day(100));
		acceptedAt(proofInForce(repeated.leadId()), day(99));
		paper.answered(repeat, proofInForce(repeated.leadId()), home.owner(), SAME);
		acceptedAt(acceptedNow(repeated.leadId(), partyOf(repeated.leadId())), day(103));
		Passed twice = ofRecord("Order Two Landlords");
		String twoOwners = caseOn(twice, home);
		decidedAt(twoOwners, day(101));
		acceptedAt(proofInForce(twice.leadId()), day(102));
		acceptedAt(acceptedNow(twice.leadId(), paper.record(recordPhone())), day(106));
		Pair pair = pair("Order Pair");
		String otherSide = ruledFor(pair, pair.winner());
		decidedAt(otherSide, day(100));
		acceptedAt(pair.waitingProof(), day(99));
		paper.answered(otherSide, pair.waitingProof(), OwnerRef.party(pair.winnerRecord()), OTHER);
		acceptedAt(acceptedNow(pair.winner().leadId(), paper.record(recordPhone())), day(107));

		List<String> sameTime = Stream.of(decision, sameDay).sorted().toList();
		List<String> expected = List.of(twoOwners, repeat, acceptance, sameTime.getFirst(), sameTime.getLast(), otherSide);
		assertEquals(expected, due(manager, expected));
	}

	private Result page(TestUser reader, int page) throws Exception {
		Result answer = api.get(reader, CASES + "?status=ANSWER_DUE&size=1&page=" + page);
		SurveyApiTestSupport.ok(answer);
		assertEquals(1, answer.body().path("items").size(), answer.rawBody());
		return answer;
	}

	@Test
	void answerDue_paging_totalAfterFilter() throws Exception {
		Home home = home("Page Home");
		List<String> mine = List.of(dueSince("Page One", home, 61), dueSince("Page Two", home, 62), dueSince("Page Three", home, 63));
		TestUser reader = staff("Page Reader", "SALES_MANAGER");
		int total = items(reader, "status=ANSWER_DUE").size();
		for (int page = 0; page < 3; page++) {
			assertEquals(mine.get(page), page(reader, page).body().path("items").path(0).path("caseId").asString());
			assertEquals(total, page(reader, page).body().path("totalElements").asInt());
		}

		workedOn(leadOf(mine.get(1)), reader);

		assertEquals(mine.get(2), page(reader, 1).body().path("items").path(0).path("caseId").asString());
		assertEquals(total - 1, page(reader, 1).body().path("totalElements").asInt());
	}

	private String leadOf(String caseId) {
		return jdbc.queryForObject("select i.lead_id from inventory_intakes i join inventory_duplicate_cases c on c.intake_id = i.id"
				+ " where c.id = ?", String.class, caseId);
	}

	@Test
	void answerDue_leavesOutWorked() throws Exception {
		Home home = home("Worked Home");
		String caseId = caseOn(ofRecord("Worked"), home);
		TestUser onTheLead = staff("Worked On Lead", "SALES_MANAGER");
		TestUser onTheHome = staff("Worked On Home", "SALES_MANAGER");
		TestUser teamLeader = staff("Worked On Nothing", "SALE_LEADER");
		for (TestUser reader : List.of(onTheLead, onTheHome, teamLeader)) {
			assertEquals(List.of(caseId), due(reader, List.of(caseId)));
		}

		workedOn(leadOf(caseId), onTheLead);
		workedOn(home.leadId(), onTheHome);

		assertEquals(List.of(), due(onTheLead, List.of(caseId)));
		assertEquals(List.of(), due(onTheHome, List.of(caseId)));
		assertEquals(403, api.get(sale, CASES + "?status=ANSWER_DUE").status());
	}

	private JsonNode item(String status, String caseId) throws Exception {
		return items(manager, "status=" + status).stream().filter(item -> caseId.equals(item.path("caseId").asString())).findFirst()
				.orElseThrow();
	}

	@Test
	void list_decided_showsDue() throws Exception {
		Home home = home("Show Home");
		Passed waiting = ofRecord("Show");
		String caseId = caseOn(waiting, home);
		assertTrue(item("DECIDED", caseId).path("ownerAnswerDue").asBoolean());
		assertEquals(item("DECIDED", caseId), item("ANSWER_DUE", caseId), "one item, in either list");
		assertTrue(api.get(manager, CASES + "/" + caseId).body().path("ownerAnswerDue").asBoolean());

		answered(manager, caseId, proofInForce(waiting.leadId()), OTHER);

		assertFalse(item("DECIDED", caseId).path("ownerAnswerDue").asBoolean(true));
		assertFalse(item("OPEN", asked("Show Open").caseId()).path("ownerAnswerDue").asBoolean(true));
	}

	@Test
	void list_unknownStatus_400() throws Exception {
		for (String status : List.of("CLOSED", "answer_due", "ANSWER_DUE,OPEN", "")) {
			Result answer = api.get(manager, CASES + "?status=" + status);
			assertRefused(400, "VALIDATION_FAILED", answer);
			assertEquals(List.of("status"), fieldsOf(answer));
		}
		assertRefused(400, "VALIDATION_FAILED", api.get(manager, CASES + "?status=ANSWER_DUE&size=51"));
	}
}
