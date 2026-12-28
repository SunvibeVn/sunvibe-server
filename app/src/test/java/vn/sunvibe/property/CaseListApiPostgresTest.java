package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.application.service.intake.IntakeEvaluator;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeViewer;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.InventoryCaseUseCase;
import vn.sunvibe.property.core.application.usecase.intake.InventoryCaseUseCase.CasePage;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.Reading;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * The lists of duplicate cases (property-create intake spec 4.3, 7.2, paper-owner spec 7.3, PL-39): each one holds exactly the
 * cases that its reader could open one by one, and costs the same statements for few cases and for many. Needs Docker.
 */
@Import(StatementCounter.Config.class)
class CaseListApiPostgresTest extends CaseAnswerApiTestBase {

	private static final List<String> STATUSES = List.of("OPEN", "DECIDED", "ANSWER_DUE");

	@Autowired
	private DuplicateCaseDomainRepository cases;

	@Autowired
	private OwnerProofDomainRepository proofs;

	@Autowired
	private IntakeTrailDomainRepository trail;

	@Autowired
	private IntakeEvaluator evaluator;

	@Autowired
	private InventoryCaseUseCase useCase;

	@Autowired
	private StatementCounter counter;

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
		Asked lost = asked("List Photo Lost");
		assertEquals(1, jdbc.update("update survey_media set content_missing_at = ? where id = ?", Timestamp.from(Instant.now()),
				lost.waiting().photoIds().getFirst()));
		names.put(lost.caseId(), "OPEN_PHOTO_LOST");
		Asked back = asked("List Open Taken Back");
		fixture.requalify(leader, back.waiting().checklistId(), "OTHER");
		names.put(back.caseId(), "OPEN_TAKEN_BACK");
		Asked again = asked("List Accepted Again");
		acceptedNow(again.leadId(), paperOwners().record(recordPhone()));
		names.put(again.caseId(), "OPEN_ACCEPTED_AGAIN");
		// The record is in use again, so only its count tells that evidence from before the stop is over
		Asked stopped = asked("List Before Stop");
		stoppedOnce(stopped.record());
		names.put(stopped.caseId(), "OPEN_BEFORE_STOP");
		String record = paperOwners().record(recordPhone());
		stoppedOnce(record);
		names.put(openCase(waiting("List After Stop", record, 7200).leadId(), home("List After Stop Home")), "OPEN_AFTER_STOP");
		// The lead has a result, and the evidence for it is older and in force as well
		Passed earlier = house(unique("List Open Result"));
		completedOnPaper(earlier, "Lê Văn Danh Sách", recordPhone());
		assertEquals(1, jdbc.update("update inventory_owner_proofs set recorded_at = recorded_at - interval '1 day' where id = ?",
				proofInForce(earlier.leadId())));
		Passed now = newSurvey(earlier, "List Open New Survey");
		selected(now.leadId(), now.spaceIds());
		acceptedNow(now.leadId(), paperOwners().record(recordPhone()));
		names.put(openCase(now.leadId(), home("List Open Second Home")), "OPEN_NEW_SURVEY");
		Home ofAccount = homeOfAccount("List Open Account Home", owner());
		names.put(openCase(ofAccount("List Open Accounts", owner(), true).leadId(), ofAccount), "OPEN_ACCOUNTS");
	}

	private void stoppedOnce(String record) {
		paperOwners().stopAll(record);
		paperOwners().active(record);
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
		// "Same person", and new evidence of that landlord is in force: it is asked again, but not beside a result of the lead
		names.put(repeated(ofRecord("Repeat"), home), "REPEAT_DUE");
		Passed before = house(unique("List Repeat Result"));
		completedOnPaper(before, "Phạm Thị Danh Sách", recordPhone());
		Passed after = newSurvey(before, "List Repeat After Result");
		selected(after.leadId(), after.spaceIds());
		acceptedNow(after.leadId(), paper.record(recordPhone()));
		names.put(repeated(after, home), "REPEAT_BESIDE_RESULT");
		// Whoever made a survey that a side stands on has no part in the case, also when that survey was taken back
		Passed back = ofRecord("Taken Back");
		names.put(decidedOn(back, home), "TAKEN_BACK");
		visitOf(back, "visit_performed_by");
		fixture.requalify(leader, back.checklistId(), "OTHER");
		// Two records own the home today, so nobody can say who its owner is
		Home shared = home("List Shared Home");
		assertEquals(1, jdbc.update("insert into property_ownerships (id, property_id, party_id, relation_type, verification_state,"
				+ " valid_from, created_at) values (?, ?, ?, 'OWNER', 'VERIFIED', ?, ?)", ids.generateId(), shared.propertyId(),
				paper.record(recordPhone()), LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).minusDays(3), Timestamp.from(Instant.now())));
		names.put(decidedOn(ofRecord("Shared"), shared), "TWO_OWNERS");

		// One intake waits in two cases, and its evidence names the landlord of the first home by now: only the second one asks
		Asked first = asked("List Two Cases");
		String second = openCase(first.leadId(), home("List Second Home"));
		ruledSame(second, OTHER);
		ruledSame(first.caseId(), SAME);
		acceptedNow(first.leadId(), first.home().record());
		names.put(first.caseId(), "FIRST_OF_TWO");
		names.put(second, "SECOND_OF_TWO_DUE");
	}

	private String repeated(Passed waiting, Home home) throws Exception {
		String caseId = decidedOn(waiting, home);
		paperOwners().answered(caseId, proofInForce(waiting.leadId()), home.owner(), SAME);
		acceptedNow(waiting.leadId(), partyOf(waiting.leadId()));
		return caseId;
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
			assertEquals(List.of("OPEN_HOME", "OPEN_PAIR", "OPEN_ACCEPTED_AGAIN", "OPEN_AFTER_STOP", "OPEN_NEW_SURVEY",
					"OPEN_ACCOUNTS"), listed(reader, "OPEN"));
			assertEquals(List.of("DUE_HOME", "DUE_ACCOUNT_HOME", "DUE_PAIR", "DUE_COMPLETED", "ANSWERED", "ACCOUNTS", "DIFFERENT",
					"REPEAT_DUE", "REPEAT_BESIDE_RESULT", "TAKEN_BACK", "TWO_OWNERS", "FIRST_OF_TWO",
					"SECOND_OF_TWO_DUE"), listed(reader, "DECIDED"));
			assertEquals(List.of("DUE_HOME", "DUE_ACCOUNT_HOME", "DUE_PAIR", "DUE_COMPLETED", "REPEAT_DUE", "TAKEN_BACK",
					"SECOND_OF_TWO_DUE"), listed(reader, "ANSWER_DUE"));
		}
	}

	@Test
	void list_whoWorkedOneSide_withoutThoseCases() throws Exception {
		arrange();

		assertEquals(List.of("OPEN_ACCEPTED_AGAIN", "OPEN_AFTER_STOP", "OPEN_NEW_SURVEY", "OPEN_ACCOUNTS"),
				listed(oneSide, "OPEN"));
		assertEquals(List.of("DUE_HOME", "ANSWERED", "REPEAT_DUE", "REPEAT_BESIDE_RESULT", "TWO_OWNERS", "FIRST_OF_TWO", "SECOND_OF_TWO_DUE"),
				listed(oneSide, "DECIDED"));
		assertEquals(List.of("DUE_HOME", "REPEAT_DUE", "SECOND_OF_TWO_DUE"), listed(oneSide, "ANSWER_DUE"));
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

	/** A home of a record that the first of two leads made and the second one links to. */
	private static Home linkedHome(TwoLeads leads) {
		return new Home(leads.home(), leads.party(), leads.first().leadId());
	}

	/** The lead was surveyed twice. Whoever made the first survey only has a part where that one links to the home. */
	@Test
	void list_leadIsASideHereAndALinkThere_eachOnItsOwn() throws Exception {
		TwoLeads leads = twoLeadsOneHome("List Side And Link", Instant.now().minusSeconds(86_400));
		TestUser surveyor = staff("List First Survey", "SALES_MANAGER");
		assertEquals(1, jdbc.update("update survey_checklist_submissions set visit_performed_by = ? where checklist_id = ?",
				surveyor.userId(), leads.second().checklistId()));
		Passed again = newSurvey(leads.second(), "List Side Again");
		selected(again.leadId(), again.spaceIds());
		acceptedNow(again.leadId(), paperOwners().record(recordPhone()));
		String asSide = openCase(again.leadId(), home("List Side Other Home"));
		String asLink = askedAbout("List Link There", linkedHome(leads)).caseId();

		List<List<Object>> items = items(surveyor, "OPEN", 50).stream().map(CaseListApiPostgresTest::item).toList();

		assertEquals(openedOneByOne(surveyor, "OPEN"), items);
		List<Object> ids = items.stream().map(List::getFirst).toList();
		assertTrue(ids.contains(asSide));
		assertFalse(ids.contains(asLink));
	}

	// ==================== the statements ====================

	/**
	 * Homes with cases of every kind that makes the lists read something; one intake of each round waits in two
	 * cases, and only the second one is asked about.
	 */
	private void grow(String text, int cases) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home home = home("Count Home " + text);
		Home accountHome = homeOfAccount("Count Account Home " + text, owner());
		Home second = home("Count Second Home " + text);
		for (int number = 0; number < cases; number++) {
			String name = "Count " + text + " " + number;
			askedAbout(name + " Open", home);
			openCase(ofAccount(name + " Account", owner(), true).leadId(), accountHome);
			decidedOn(ofRecord(name + " Due"), home);
			decidedOn(ofRecord(name + " Account Home"), accountHome);
			Passed answered = ofRecord(name + " Answered");
			paper.answered(decidedOn(answered, home), proofInForce(answered.leadId()), home.owner(), OTHER);
			Pair pair = pair(name + " Pair");
			paper.ruledSame(pair.caseId(), intakeId(pair.winner().leadId()));
			Passed twice = ofRecord(name + " Twice");
			paper.answered(decidedOn(twice, home), proofInForce(twice.leadId()), home.owner(), OTHER);
			decidedOn(twice, second);
		}
	}

	private long statements(TestUser reader, String status, AtomicReference<CasePage> answer) {
		IntakeActor actor = new IntakeActor(new IntakeViewer(reader.userId(), true), false, true, true);
		return counter.count(() -> answer.set(useCase.list(actor, status, 0, 50)));
	}

	/** The rows are read in parts of up to 250 cases, and a page has rows of its own: both sizes stay in one part and one page. */
	@Test
	void list_fewCasesOrMany_sameStatements() throws Exception {
		grow("Few", 1);
		Map<String, Long> few = new LinkedHashMap<>();
		Map<String, Long> totals = new LinkedHashMap<>();
		AtomicReference<CasePage> answer = new AtomicReference<>();
		for (String status : STATUSES) {
			few.put(status, statements(manager, status, answer));
			totals.put(status, answer.get().totalElements());
		}

		grow("Many", 4);

		Map<String, Long> many = new LinkedHashMap<>();
		for (String status : STATUSES) {
			many.put(status, statements(manager, status, answer));
			assertTrue(answer.get().totalElements() >= totals.get(status) + 8, status);
			assertEquals(answer.get().totalElements(), answer.get().items().size(), status);
			assertTrue(stored(status).size() < 250, status);
		}
		assertEquals(few, many);
	}

	/** Homes with so many links each, and two cases about every one of them. */
	private void growLinks(String text, int homes, int links) throws Exception {
		for (int number = 0; number < homes; number++) {
			String name = "Links " + text + " " + number;
			TwoLeads leads = twoLeadsOneHome(name, Instant.now().minusSeconds(86_400));
			for (int link = 1; link < links; link++) {
				Passed more = selectedHouse(name + " More " + link);
				acceptedNow(more.leadId(), leads.party());
				readyToLinkThere(more, leads.home());
				completed(more.leadId());
			}
			askedAbout(name + " Open", linkedHome(leads));
			decidedOn(ofRecord(name + " Due"), linkedHome(leads));
		}
	}

	@Test
	void list_fewLinksOrMany_sameStatements() throws Exception {
		growLinks("Few", 1, 1);
		Map<String, Long> few = new LinkedHashMap<>();
		Map<String, Long> listed = new LinkedHashMap<>();
		AtomicReference<CasePage> answer = new AtomicReference<>();
		for (String status : STATUSES) {
			few.put(status, statements(manager, status, answer));
			listed.put(status, answer.get().totalElements());
		}

		growLinks("Many", 3, 3);

		Map<String, Long> many = new LinkedHashMap<>();
		for (String status : STATUSES) {
			many.put(status, statements(manager, status, answer));
			assertTrue(answer.get().totalElements() >= listed.get(status) + 3, status);
		}
		assertEquals(few, many);
	}

	// ==================== the two reads of many leads ====================

	private List<String> leads() {
		return jdbc.queryForList("select distinct lead_id from inventory_intakes order by lead_id", String.class);
	}

	private static List<String> unknown(int count) {
		return IntStream.range(0, count).mapToObj(number -> String.format("01JN0LEAD%017d", number)).toList();
	}

	/** Fills up to the most leads that one call takes. */
	private static List<String> withUnknown(List<String> known) {
		List<String> all = new ArrayList<>(known);
		all.addAll(unknown(250 - known.size()));
		return all;
	}

	@Test
	void proofs_findByLeadIds_asOneByOne() throws Exception {
		arrange();
		List<String> known = leads();
		AtomicReference<List<OwnerProof>> answer = new AtomicReference<>();

		assertEquals(1, counter.count(() -> answer.set(proofs.findByLeadIds(withUnknown(known)))));

		Map<String, List<String>> together = new LinkedHashMap<>();
		answer.get().forEach(proof -> together.computeIfAbsent(proof.getBinding().leadId(), lead -> new ArrayList<>()).add(proof.getId()));
		Map<String, List<String>> alone = new LinkedHashMap<>();
		for (String leadId : known) {
			List<String> ofLead = proofs.findByLeadId(leadId).stream().map(OwnerProof::getId).toList();
			if (!ofLead.isEmpty()) {
				alone.put(leadId, ofLead);
			}
		}
		assertEquals(alone, together);
		assertTrue(alone.values().stream().anyMatch(ofLead -> ofLead.size() > 1), "a lead with an order to keep");
	}

	@Test
	void trail_actorsOfLeads_asOneByOne() throws Exception {
		arrange();
		List<String> known = leads();
		AtomicReference<Map<String, Set<String>>> answer = new AtomicReference<>();

		assertEquals(1, counter.count(() -> answer.set(trail.actorsOfLeads(withUnknown(known)))));

		Map<String, Set<String>> alone = known.stream().collect(Collectors.toMap(Function.identity(), trail::actorsOfLead));
		alone.values().removeIf(Set::isEmpty);
		assertEquals(alone, answer.get());
		assertTrue(alone.values().stream().anyMatch(actors -> actors.contains(oneSide.userId()) && actors.size() > 1));
	}

	@Test
	void readsOfManyLeads_noneOrTooMany_noStatement() {
		assertEquals(0, counter.count(() -> {
			assertEquals(List.of(), proofs.findByLeadIds(List.of()));
			assertEquals(Map.of(), trail.actorsOfLeads(List.of()));
			assertThrows(IllegalArgumentException.class, () -> proofs.findByLeadIds(unknown(251)));
			assertThrows(IllegalArgumentException.class, () -> trail.actorsOfLeads(unknown(251)));
		}));
	}
}
