package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.application.service.intake.IntakeEvaluator;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.Reading;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * The lists of duplicate cases (property-create intake spec 4.3, 7.2, paper-owner spec 7.3, PL-39): each one holds exactly the
 * cases that its reader could open one by one. Needs Docker.
 */
class CaseListApiPostgresTest extends CaseAnswerApiTestBase {

	private static final List<String> STATUSES = List.of("OPEN", "DECIDED", "ANSWER_DUE");

	@Autowired
	private DuplicateCaseDomainRepository cases;

	@Autowired
	private IntakeEvaluator evaluator;

	/** The cases by what they are, in the order they were opened. */
	private final Map<String, String> names = new LinkedHashMap<>();
	private TestUser teamLeader;
	private TestUser oneSide;

	@Override
	String phonePrefix() {
		return "0812";
	}

	// ==================== the cases ====================

	private Passed ofRecord(String text) throws Exception {
		return waiting("List " + text, paperOwners().record(recordPhone()), 7200);
	}

	private String decidedOn(Passed waiting, Home home) {
		return paperOwners().caseDecided(intakeId(waiting.leadId()), home.propertyId());
	}

	/** Built once, on first use. */
	private void arrange() throws Exception {
		if (!names.isEmpty()) {
			return;
		}
		teamLeader = staff("List Leader", "SALE_LEADER");
		oneSide = staff("List One Side", "SALE_LEADER", "SALES_MANAGER");
		arrangeOpen();
		arrangeDecided();
	}

	/** Every way to have worked a side is there once: a step, the earlier and the present assignee, and the survey visit. */
	private void arrangeOpen() throws Exception {
		Asked home = asked("List Open Home");
		workedOn(home.leadId(), oneSide);
		names.put(home.caseId(), "OPEN_HOME");
		Pair pair = pair("List Open Pair");
		fixture.checklists().reassign(leader, pair.winner().leadId(), oneSide);
		fixture.checklists().reassign(leader, pair.winner().leadId(), sale);
		names.put(pair.caseId(), "OPEN_PAIR");
		Pair dead = pair("List Dead Pair");
		close(dead.winner().leadId());
		names.put(dead.caseId(), "OPEN_DEAD");
		// The lead has a result with evidence of its own, on a survey that a manager took back
		Passed earlier = house(unique("List Open Result"));
		completedOnPaper(earlier, "Lê Văn Danh Sách", recordPhone());
		Passed now = newSurvey(earlier, "List Open New Survey");
		selected(now.leadId(), now.spaceIds());
		acceptedNow(now.leadId(), paperOwners().record(recordPhone()));
		names.put(openCase(now.leadId(), home("List Open Second Home")), "OPEN_NEW_SURVEY");
		Home ofAccount = homeOfAccount("List Open Account Home", owner());
		names.put(openCase(ofAccount("List Open Accounts", owner(), true).leadId(), ofAccount), "OPEN_ACCOUNTS");
	}

	private void arrangeDecided() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home home = home("List Home");
		Home accountHome = homeOfAccount("List Account Home", owner());
		workedOn(accountHome.leadId(), oneSide);
		names.put(decidedOn(ofRecord("Due Home"), home), "DUE_HOME");
		names.put(decidedOn(ofRecord("Due Account Home"), accountHome), "DUE_ACCOUNT_HOME");
		Pair pair = pair("List Due Pair");
		paper.ruledSame(pair.caseId(), intakeId(pair.winner().leadId()));
		fixture.checklists().reassign(leader, pair.winner().leadId(), oneSide);
		names.put(pair.caseId(), "DUE_PAIR");

		Passed winner = house(unique("List Completed Winner"));
		acceptedEvidence(winner, "Trần Thị Danh Sách", recordPhone());
		Passed loser = ofRecord("Completed Loser");
		names.put(paper.pairDecided(intakeId(loser.leadId()), intakeId(winner.leadId())), "DUE_COMPLETED");
		readyToComplete(winner);
		completed(winner.leadId());
		visitOf(loser, "visit_performed_by");

		Passed answered = ofRecord("Answered");
		String answeredCase = decidedOn(answered, home);
		paper.answered(answeredCase, proofInForce(answered.leadId()), home.owner(), OTHER);
		names.put(answeredCase, "ANSWERED");
		names.put(decidedOn(ofAccount("List Accounts", owner(), true), accountHome), "ACCOUNTS");
		Asked different = asked("List Different");
		jdbc.update("update inventory_duplicate_cases set status = 'DECIDED', outcome = 'DIFFERENT_ASSET', basis = 'Two houses',"
				+ " decided_by_user_id = ?, decided_at = ? where id = ?", manager.userId(), Timestamp.from(Instant.now()), different.caseId());
		visitOf(different.waiting(), "visit_recorded_by");
		names.put(different.caseId(), "DIFFERENT");

		// One intake waits in two cases, and its evidence names the landlord of the first home by now: only the second one asks
		Asked first = asked("List Two Cases");
		String second = openCase(first.leadId(), home("List Second Home"));
		ruledSame(second, OTHER);
		ruledSame(first.caseId(), SAME);
		acceptedNow(first.leadId(), first.home().record());
		names.put(first.caseId(), "FIRST_OF_TWO");
		names.put(second, "SECOND_OF_TWO_DUE");
	}

	/** The visit behind this intake was made, or written down, by the one who worked a side. */
	private void visitOf(Passed passed, String column) {
		assertEquals(1, jdbc.update("update survey_checklist_submissions set " + column + " = ? where checklist_id = ?",
				oneSide.userId(), passed.checklistId()));
	}

	// ==================== the lists and the single case ====================

	private Result page(TestUser reader, String status, int size, int page) throws Exception {
		Result answer = api.get(reader, CASES + "?status=" + status + "&size=" + size + "&page=" + page);
		SurveyApiTestSupport.ok(answer);
		return answer;
	}

	/** Every item, page after page; each page is full but the last, and says the same total. */
	private List<JsonNode> items(TestUser reader, String status, int size) throws Exception {
		List<JsonNode> items = new ArrayList<>();
		int total = page(reader, status, size, 0).body().path("totalElements").asInt();
		for (int page = 0; page <= total / size + 1; page++) {
			JsonNode body = page(reader, status, size, page).body();
			assertEquals(total, body.path("totalElements").asInt());
			assertEquals(Math.max(0, Math.min(size, total - page * size)), body.path("items").size(), body.toString());
			body.path("items").forEach(items::add);
		}
		assertEquals(total, items.size());
		return items;
	}

	/** The cases that could stand in the list, in its order. */
	private List<String> stored(String status) {
		if (status.equals("ANSWER_DUE")) {
			return cases.findAnswerDueCandidates(LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")), 500).stream().map(DuplicateCase::getId)
					.toList();
		}
		return jdbc.queryForList("select id from inventory_duplicate_cases where status = ? order by created_at, id", String.class, status);
	}

	/** What a decision asks about the case by itself: a stored status stays OPEN when a side has died. */
	private boolean takesADecision(String caseId) {
		return Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(status -> CasePolicy.read(
				evaluator.caseFacts(cases.findById(caseId).orElseThrow())) == Reading.OPEN));
	}

	/** What this reader gets of the stored cases when each is opened by itself, as items of the list. */
	private List<List<Object>> openedOneByOne(TestUser reader, String status) throws Exception {
		List<List<Object>> items = new ArrayList<>();
		for (String caseId : stored(status)) {
			Result opened = api.get(reader, CASES + "/" + caseId);
			if (opened.status() == 403) {
				assertRefused(403, "CASE_NOT_ALLOWED", opened);
				continue;
			}
			SurveyApiTestSupport.ok(opened);
			JsonNode body = opened.body();
			boolean due = body.path("ownerAnswerDue").asBoolean();
			if (status.equals("OPEN") ? takesADecision(caseId) : status.equals("DECIDED") || due) {
				items.add(List.of(caseId, body.path("intake").path("leadCode").asString(), body.path("intake").path("wardName").asString(),
						time(caseRow(caseId).get("created_at")), due));
			}
		}
		return items;
	}

	private static List<Object> item(JsonNode item) {
		return List.of(item.path("caseId").asString(), item.path("leadCode").asString(), item.path("wardName").asString(),
				Instant.parse(item.path("createdAt").asString()), item.path("ownerAnswerDue").asBoolean());
	}

	/** The list of this reader, by the names of the cases, once it was found to be what the single cases say. */
	private List<String> listed(TestUser reader, String status) throws Exception {
		List<JsonNode> items = items(reader, status, 50);
		assertEquals(openedOneByOne(reader, status), items.stream().map(CaseListApiPostgresTest::item).toList(), status);
		assertEquals(items, items(reader, status, 3), "the same list in small pages");
		return items.stream().map(item -> names.get(item.path("caseId").asString())).filter(name -> name != null).toList();
	}

	@Test
	void list_whoWorkedNoSide_everyCaseOfTheStatus() throws Exception {
		arrange();
		for (TestUser reader : List.of(manager, teamLeader)) {
			assertEquals(List.of("OPEN_HOME", "OPEN_PAIR", "OPEN_NEW_SURVEY", "OPEN_ACCOUNTS"), listed(reader, "OPEN"));
			assertEquals(List.of("DUE_HOME", "DUE_ACCOUNT_HOME", "DUE_PAIR", "DUE_COMPLETED", "ANSWERED", "ACCOUNTS", "DIFFERENT",
					"FIRST_OF_TWO", "SECOND_OF_TWO_DUE"), listed(reader, "DECIDED"));
			assertEquals(List.of("DUE_HOME", "DUE_ACCOUNT_HOME", "DUE_PAIR", "DUE_COMPLETED", "SECOND_OF_TWO_DUE"),
					listed(reader, "ANSWER_DUE"));
		}
	}

	@Test
	void list_whoWorkedOneSide_withoutThoseCases() throws Exception {
		arrange();

		assertEquals(List.of("OPEN_NEW_SURVEY", "OPEN_ACCOUNTS"), listed(oneSide, "OPEN"));
		assertEquals(List.of("DUE_HOME", "ANSWERED", "FIRST_OF_TWO", "SECOND_OF_TWO_DUE"), listed(oneSide, "DECIDED"));
		assertEquals(List.of("DUE_HOME", "SECOND_OF_TWO_DUE"), listed(oneSide, "ANSWER_DUE"));
	}

	@Test
	void list_whoWorkedEveryLead_nothing() throws Exception {
		arrange();
		TestUser everywhere = staff("List Everywhere", "SALES_MANAGER");
		jdbc.update("insert into inventory_intake_events (intake_id, actor_user_id, action, occurred_at) select id, ?, 'SELECTION', ?"
				+ " from inventory_intakes", everywhere.userId(), Timestamp.from(Instant.now()));

		for (String status : STATUSES) {
			assertEquals(List.of(), listed(everywhere, status));
			assertEquals(0, page(everywhere, status, 20, 0).body().path("totalElements").asInt());
		}
	}
}
