package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.domain.policy.intake.AddressNormalizer;
import vn.sunvibe.survey.ChecklistApiTestSupport;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * What a case shows of the links of its home and of the rulings before it, and who may rule on it (property-create intake spec
 * 4.10, SP-7, SP-8, S-33), through the real filter chain. Needs Docker.
 */
class SurveyedPlaceCaseApiPostgresTest extends SurveyedPlaceApiTestBase {

	private static final String PERFORMED = "visit_performed_by";
	private static final String RECORDED = "visit_recorded_by";

	@Override
	String phonePrefix() {
		return "0375";
	}

	// ==================== homes, links and cases ====================

	/** A home, a lead whose completed link names it, and an intake with an open case about it. */
	private record Met(String home, TestUser owner, Passed link, Passed asking, String caseId) {
	}

	private Passed asksForACreate(Passed passed) throws Exception {
		Result answer = createTarget(passed.leadId(), null);
		SurveyApiTestSupport.ok(answer);
		assertEquals("CASE_OPEN", answer.body().path("status").asString());
		return passed;
	}

	/** The home stands elsewhere, and the create was surveyed at the place of the link. */
	private Met metAtTheLink(String text) throws Exception {
		TestUser owner = owner();
		String place = unique(text);
		String home = homeAt(unique(text + " Stored"), owner);
		Passed link = checkedHouse(place, owner);
		linked(link, home);
		Passed asking = asksForACreate(checkedHouse(place, owner()));
		return new Met(home, owner, link, asking, caseOf(asking, "ADDRESS"));
	}

	private Met metByPin() throws Exception {
		TestUser owner = owner();
		BigDecimal longitude = new BigDecimal("108.1500000");
		String home = homeAt(unique("Case Pin Stored"), owner);
		Passed link = fixture.whole(leader, sale, "HOUSE", unique("Case Pin Linked"), new BigDecimal("16.2000000"), longitude);
		onAccountPath(() -> checked(link, owner));
		linked(link, home);
		Passed asking = fixture.whole(leader, sale, "HOUSE", unique("Case Pin Asking"), new BigDecimal("16.2004000"), longitude);
		onAccountPath(() -> checked(asking, owner()));
		return new Met(home, owner, link, asksForACreate(asking), caseOf(asking, "PIN"));
	}

	private Met metByLinkPlace() throws Exception {
		TestUser owner = owner();
		String home = homeAt(unique("Case Place Stored"), owner);
		Passed link = checkedHouse(unique("Case Place Linked"), owner);
		linked(link, home);
		Passed asking = checkedHouse(unique("Case Place Asking"), owner);
		SurveyApiTestSupport.ok(link(asking, home));
		return new Met(home, owner, link, asking, caseOf(asking, "LINK_PLACE"));
	}

	/** The flat stands where the create was surveyed, and only the link, surveyed elsewhere, brought the code that both have. */
	private Met metByCode() throws Exception {
		TestUser owner = owner();
		String place = unique("Case Code");
		String home = property(owner.userId(), WARD, WARD_NAME, place, "APARTMENT", AddressNormalizer.normalize(place));
		ownership(home, owner.userId());
		unit(home, "U1", "AVAILABLE");
		Passed link = fixture.whole(leader, sale, "APARTMENT", unique("Case Code Linked"));
		onAccountPath(() -> checked(link, owner));
		linked(link, home);
		Passed asking = fixture.whole(leader, sale, "APARTMENT", place);
		onAccountPath(() -> checked(asking, owner()));
		return new Met(home, owner, link, asksForACreate(asking), caseOf(asking, "ADDRESS"));
	}

	// ==================== who may rule (SP-8) ====================

	private interface Part {
		void of(TestUser user) throws Exception;
	}

	private Result opened(TestUser reader, String caseId) throws Exception {
		return api.get(reader, CASES + "/" + caseId);
	}

	/** A manager who sees this case takes this part, and then neither lists nor reads nor decides it any more; others still do. */
	private void assertShutsOut(String caseId, String status, Part part) throws Exception {
		TestUser reader = staff("Case Part " + SEQUENCE.incrementAndGet(), "SALES_MANAGER");
		assertTrue(listedIds(reader, status).contains(caseId), "listed for whoever has no part in it");

		part.of(reader);

		List<String> ofOthers = listedIds(manager, status);
		assertTrue(ofOthers.contains(caseId));
		assertEquals(ofOthers.stream().filter(id -> !id.equals(caseId)).toList(), listedIds(reader, status));
		assertRefused(403, "CASE_NOT_ALLOWED", opened(reader, caseId));
		assertRefused(403, "CASE_NOT_ALLOWED", decide(reader, caseId, decision(caseId, "DIFFERENT_ASSET", null, null)));
	}

	/** This user made, or wrote down, the visit of this survey, and a manager takes the survey back afterwards. */
	private Part surveyed(Passed passed, String column) {
		return user -> {
			assertEquals(1, jdbc.update("update survey_checklist_submissions set " + column + " = ? where checklist_id = ?",
					user.userId(), passed.checklistId()));
			fixture.requalify(leader, passed.checklistId(), "OTHER");
		};
	}

	@Test
	void case_workerOfALinkedLead_403() throws Exception {
		for (Met met : List.of(metAtTheLink("Case Worker"), metByPin(), metByLinkPlace(), metByCode())) {
			assertShutsOut(met.caseId(), "OPEN", user -> workedOn(met.link().leadId(), user));
			SurveyApiTestSupport.ok(decide(manager, met.caseId(), decision(met.caseId(), "DIFFERENT_ASSET", null, null)));
		}
	}

	@ParameterizedTest
	@ValueSource(strings = {PERFORMED, RECORDED})
	void case_surveyorOfAMarkedLink_403(String column) throws Exception {
		Met met = metAtTheLink("Case Link Survey");

		assertShutsOut(met.caseId(), "OPEN", surveyed(met.link(), column));
	}

	@Test
	void case_surveyorOfAMarkedOriginIntake_403() throws Exception {
		String place = unique("Case Origin Survey");
		Passed origin = house(place);
		onAccountPath(() -> createdHouse(origin, owner()));
		Passed asking = asksForACreate(checkedHouse(place, owner()));

		assertShutsOut(caseOf(asking, "ADDRESS"), "OPEN", surveyed(origin, PERFORMED));
	}

	/** An open case of an intake whose survey was taken back is over, so it is in no list; a decided one stays there. */
	@Test
	void case_surveyorOfAMarkedAskingIntake_403() throws Exception {
		Met met = metAtTheLink("Case Asking Survey");
		ruled(met.caseId(), "DIFFERENT_ASSET", null);
		assertShutsOut(met.caseId(), "DECIDED", surveyed(met.asking(), PERFORMED));

		for (boolean theOtherSide : List.of(false, true)) {
			String place = unique("Case Pair Survey");
			Passed other = checkedHouse(place, owner());
			Passed asking = asksForACreate(checkedHouse(place, owner()));
			String pair = caseOf(asking, "INTAKE");
			ruled(pair, "DIFFERENT_ASSET", null);
			assertShutsOut(pair, "DECIDED", surveyed(theOtherSide ? other : asking, RECORDED));
		}

		Met open = metAtTheLink("Case Asking Open");
		TestUser surveyor = staff("Case Open Surveyor", "SALES_MANAGER");
		surveyed(open.asking(), PERFORMED).of(surveyor);
		assertRefused(403, "CASE_NOT_ALLOWED", opened(surveyor, open.caseId()));
		SurveyApiTestSupport.ok(opened(manager, open.caseId()));
	}

	/** A home of a record that one lead made and another one links to. */
	private TwoLeads linkedOnPaper(String text) throws Exception {
		return twoLeadsOneHome(text, Instant.now().minusSeconds(86_400));
	}

	/** On paper the lead and the evidence of a link count too, for whoever answers about the two owners. */
	@Test
	void answer_workerOfALinkedLead_403() throws Exception {
		TwoLeads leads = linkedOnPaper("Answer Linked");
		Home home = new Home(leads.home(), leads.party(), leads.first().leadId());
		Passed link = leads.second();
		Asked asked = askedAbout("Answer Linked Case", home);
		ruledSame(asked.caseId(), OTHER);
		TestUser worker = staff("Answer Linked Worker", "SALES_MANAGER");
		TestUser recorder = staff("Answer Linked Recorder", "SALES_MANAGER");
		workedOn(link.leadId(), worker);
		recordedBy(proofInForce(link.leadId()), recorder);

		for (TestUser user : List.of(worker, recorder)) {
			assertAnswerRefused(403, "CASE_NOT_ALLOWED", user, asked.caseId(),
					ownerAnswer(asked.caseId(), proofInForce(asked.leadId()), null, SAME));
		}
	}

	@Test
	void cancel_workerOfALinkedLead_403() throws Exception {
		TwoLeads leads = linkedOnPaper("Cancel Linked");
		Passed waiting = waiting("Cancel Linked Case", paperOwners().record(recordPhone()), 7200);
		paperOwners().caseDecided(intakeId(waiting.leadId()), leads.home());
		TestUser worker = staff("Cancel Linked Worker", "SALES_MANAGER");
		workedOn(leads.second().leadId(), worker);
		Map<String, Object> body = cancellation(checkContextOk(worker, waiting.leadId()));

		assertRefused(403, "CASE_NOT_ALLOWED", cancelPaper(worker, waiting.leadId(), body));

		SurveyApiTestSupport.ok(cancelPaper(manager, waiting.leadId(), body));
	}

	// ==================== what the manager sees (SP-7) ====================

	private record Seen(String leadCode, String addressText, List<String> codes, boolean atIntakePlace, boolean markedWrongAsset,
						boolean surveyCurrent, boolean ruledOut) {
	}

	private record Earlier(String caseId, String signal, String outcome) {
	}

	private JsonNode candidateOf(String caseId) throws Exception {
		Result answer = opened(manager, caseId);
		SurveyApiTestSupport.ok(answer);
		return answer.body().path("candidate");
	}

	private static List<Seen> places(JsonNode candidate) {
		assertTrue(candidate.path("surveyedPlaces").isArray(), candidate.toString());
		List<Seen> seen = new ArrayList<>();
		candidate.path("surveyedPlaces").forEach(place -> {
			assertEquals(7, place.size(), place.toString());
			List<String> codes = new ArrayList<>();
			place.path("codes").forEach(code -> codes.add(code.asString()));
			seen.add(new Seen(place.path("leadCode").asString(), place.path("addressText").asString(), codes,
					place.path("atIntakePlace").asBoolean(), place.path("markedWrongAsset").asBoolean(),
					place.path("surveyCurrent").asBoolean(), place.path("ruledOut").asBoolean()));
		});
		return seen;
	}

	/** Each ruling says when it was given. */
	private List<Earlier> rulings(JsonNode candidate) {
		assertTrue(candidate.path("earlierRulings").isArray(), candidate.toString());
		List<Earlier> earlier = new ArrayList<>();
		candidate.path("earlierRulings").forEach(ruling -> {
			String caseId = ruling.path("caseId").asString();
			assertEquals(4, ruling.size(), ruling.toString());
			assertEquals(time(caseRow(caseId).get("decided_at")), Instant.parse(ruling.path("decidedAt").asString()));
			earlier.add(new Earlier(caseId, ruling.path("signal").asString(), ruling.path("outcome").asString()));
		});
		return earlier;
	}

	private String leadCode(Passed passed) {
		return jdbc.queryForObject("select request_code from owner_leads where id = ?", String.class, passed.leadId());
	}

	private Seen seen(Passed link, String address, String code, boolean atIntakePlace, boolean markedWrongAsset, boolean current,
			boolean ruledOut) {
		return new Seen(leadCode(link), AddressNormalizer.normalize(address), List.of(code), atIntakePlace, markedWrongAsset, current,
				ruledOut);
	}

	private Passed linkedFrom(String address, TestUser owner, String home) throws Exception {
		Passed link = checkedHouse(address, owner);
		linked(link, home);
		return link;
	}

	@Test
	void read_surveyedPlaces_eachLinkOfTheHome() throws Exception {
		TestUser owner = owner();
		String place = unique("Seen Here");
		String elsewhere = unique("Seen Elsewhere");
		String home = homeAt(unique("Seen Stored"), owner);
		Passed here = linkedFrom(place, owner, home);
		Passed there = linkedFrom(elsewhere, owner, home);
		Passed wrong = linkedFrom(place, owner, home);
		Passed other = linkedFrom(place, owner, home);
		jdbc.update("update inventory_unit_mappings set space_code = 'B7' where intake_id = ?", intakeId(there.leadId()));
		fixture.requalify(leader, wrong.checklistId(), "WRONG_ASSET");
		fixture.requalify(leader, other.checklistId(), "OTHER");
		Passed asking = asksForACreate(checkedHouse(place, owner()));

		JsonNode candidate = candidateOf(caseOf(asking, "ADDRESS"));

		assertEquals(List.of(seen(here, place, "A1", true, false, true, false), seen(there, elsewhere, "B7", false, false, true, false),
				seen(wrong, place, "A1", true, true, false, false), seen(other, place, "A1", true, false, false, false)), places(candidate));
		assertEquals(List.of(), rulings(candidate));
	}

	/** The requirement of the lead changes once its survey was taken back, so the lead goes on in a new cycle. */
	private void requirementChanged(Passed passed) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("expectedVersion", survey.version(passed.leadId()));
		body.put("newIntent", "SHORT_TERM_RENT");
		body.put("askingPrice", null);
		body.put("reason", "Owner changed plans");
		body.put("basis", ChecklistApiTestSupport.basis(today(), "Owner called"));
		SurveyApiTestSupport.ok(api.post(leader, LEADS + "/" + passed.leadId() + "/intent-changes", body));
	}

	@Test
	void read_surveyedPlaces_currentSurvey_followsTheLead() throws Exception {
		TestUser owner = owner();
		String place = unique("Current Survey");
		String home = homeAt(unique("Current Survey Stored"), owner);
		List<Passed> links = new ArrayList<>();
		for (int number = 0; number < 8; number++) {
			links.add(linkedFrom(place, owner, home));
		}
		hold(links.get(1).leadId());
		closed(links.get(2).leadId());
		assertEquals(1, jdbc.update("update survey_media set content_missing_at = ? where id = ?", Timestamp.from(Instant.now()),
				links.get(3).photoIds().getFirst()));
		fixture.requalify(leader, links.get(4).checklistId(), "WRONG_ASSET");
		for (Passed marked : links.subList(5, 8)) {
			fixture.requalify(leader, marked.checklistId(), "OTHER");
		}
		requirementChanged(links.get(6));
		fixture.revisit(leader, sale, links.get(7).leadId(), "WHOLE", "HOUSE", place, "A1");
		Passed asking = asksForACreate(checkedHouse(place, owner()));

		List<Seen> places = places(candidateOf(caseOf(asking, "ADDRESS")));

		assertEquals(links.stream().map(this::leadCode).toList(), places.stream().map(Seen::leadCode).toList());
		assertEquals(List.of(true, true, true, true, false, false, false, false), places.stream().map(Seen::surveyCurrent).toList());
		assertEquals(List.of(false, false, false, false, true, false, false, false), places.stream().map(Seen::markedWrongAsset).toList());
	}

	/** The lead was surveyed again, and the manager ruled that this later survey is of another asset than its result. */
	@Test
	void read_surveyedPlaces_laterRulingAgainstTheResult() throws Exception {
		TestUser owner = owner();
		String place = unique("Ruled Out");
		String home = homeAt(unique("Ruled Out Stored"), owner);
		Passed link = linkedFrom(place, owner, home);
		Passed untouched = linkedFrom(place, owner, home);
		Passed again = newSurvey(link, "Ruled Out Again");
		onAccountPath(() -> checked(again, owner));
		SurveyApiTestSupport.ok(link(again, home));
		ruled(caseOf(again, "LINK_PLACE"), "DIFFERENT_ASSET", null);
		Passed asking = asksForACreate(checkedHouse(place, owner()));

		List<Seen> places = places(candidateOf(caseOf(asking, "ADDRESS")));

		assertEquals(List.of(seen(link, place, "A1", true, false, false, true), seen(untouched, place, "A1", true, false, true, false)),
				places);
	}

	@Test
	void read_earlierRulings_onThisHome() throws Exception {
		TestUser owner = owner();
		String place = unique("Earlier Home");
		String home = homeAt(unique("Earlier Home Stored"), owner);
		linkedFrom(place, owner, home);
		Passed asking = checkedHouse(place, owner);
		SurveyApiTestSupport.ok(link(asking, home));
		String aboutTheLink = caseOf(asking, "LINK_PLACE");
		ruled(aboutTheLink, "DIFFERENT_ASSET", null);
		asksForACreate(asking);
		String first = caseOf(asking, "ADDRESS");
		ruled(first, "DIFFERENT_ASSET", null);
		linkedFrom(place, owner, home);

		asksForACreate(asking);

		assertEquals(List.of(new Earlier(aboutTheLink, "LINK_PLACE", "DIFFERENT_ASSET"), new Earlier(first, "ADDRESS", "DIFFERENT_ASSET")),
				rulings(candidateOf(caseOf(asking, "ADDRESS"))));
	}

	/** Neither in the answer of its own decision nor later; and an older case names no ruling that came after it. */
	@Test
	void read_earlierRulings_neverTheCaseItself() throws Exception {
		Met met = metAtTheLink("Never Itself");

		assertEquals(List.of(), rulings(ruled(met.caseId(), "DIFFERENT_ASSET", null).body().path("candidate")));

		linkedFrom(unique("Never Itself Again"), met.owner(), met.home());
		asksForACreate(met.asking());
		String second = caseOf(met.asking(), "ADDRESS");
		List<Earlier> onlyTheFirst = List.of(new Earlier(met.caseId(), "ADDRESS", "DIFFERENT_ASSET"));
		assertEquals(onlyTheFirst, rulings(ruled(second, "DIFFERENT_ASSET", null).body().path("candidate")));
		assertEquals(onlyTheFirst, rulings(candidateOf(second)));
		assertEquals(List.of(), rulings(candidateOf(met.caseId())));
	}

	/** A ruling between two leads counts once the other one has completed on this home, and not while it has not. */
	@Test
	void read_earlierRulings_withALeadThatCompletedOnIt() throws Exception {
		TestUser owner = owner();
		String place = unique("Earlier Lead");
		String home = homeAt(unique("Earlier Lead Stored"), owner);
		Passed completes = checkedHouse(place, owner);
		Passed asking = asksForACreate(checkedHouse(place, owner()));
		String withTheFirst = caseOf(asking, "INTAKE");
		ruled(withTheFirst, "DIFFERENT_ASSET", null);
		checkedHouse(place, owner());
		asksForACreate(asking);
		ruled(caseOf(asking, "INTAKE"), "DIFFERENT_ASSET", null);
		linked(completes, home);

		asksForACreate(asking);

		assertEquals(List.of(new Earlier(withTheFirst, "INTAKE", "DIFFERENT_ASSET")), rulings(candidateOf(caseOf(asking, "ADDRESS"))));
	}

	@Test
	void read_noLinks_emptyLists() throws Exception {
		String place = unique("No Links");
		homeAt(place, owner());
		checkedHouse(place, owner());
		Passed asking = asksForACreate(checkedHouse(place, owner()));

		for (String signal : List.of("ADDRESS", "INTAKE")) {
			JsonNode candidate = candidateOf(caseOf(asking, signal));
			assertEquals(List.of(), places(candidate));
			assertEquals(List.of(), rulings(candidate));
		}
	}
}
