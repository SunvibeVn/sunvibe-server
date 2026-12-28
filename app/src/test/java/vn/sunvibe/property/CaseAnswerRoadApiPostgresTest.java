package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * Two leads of one home and two landlord records, from the first case to the last answer, by commands alone (property-create
 * paper-owner spec 4.10, 4.11). Needs Docker.
 */
class CaseAnswerRoadApiPostgresTest extends CaseAnswerApiTestBase {

	private static final String FIRST = "Mai Thị Đầu Đường";
	private static final String SECOND = "Mai Thị Cuối Đường";

	@Override
	String phonePrefix() {
		return "0813";
	}

	private JsonNode caseOf(TestUser reader, String caseId) throws Exception {
		Result answer = api.get(reader, CASES + "/" + caseId);
		SurveyApiTestSupport.ok(answer);
		return answer.body();
	}

	/** Nobody has to answer now, and of these two managers only whoever did not give the last answer may correct it. */
	private void assertSettled(String caseId, String proofId, TestUser author, TestUser other) throws Exception {
		for (TestUser reader : List.of(author, other)) {
			JsonNode read = caseOf(reader, caseId);
			assertEquals(false, read.path("ownerAnswerDue").asBoolean(true), read.toString());
			JsonNode about = read.path("ownerAnswers").values().stream()
					.filter(answer -> proofId.equals(answer.path("proofId").asString())).findFirst().orElseThrow();
			assertEquals(reader == other, about.path("mayAnswer").asBoolean(reader != other), read.toString());
		}
	}

	private String paperState(String leadId) throws Exception {
		return blockOk(sale, leadId).path("paperOwner").path("state").asString();
	}

	@Test
	void answer_correctedOnCompletedRow_wayBack() throws Exception {
		TestUser third = staff("Road Third Manager", "SALES_MANAGER");
		Passed first = house(unique("Road Home"));
		String phoneOfFirst = recordPhone();
		String home = completedOnPaper(first, FIRST, phoneOfFirst).path("propertyId").asString();
		String recordOfFirst = partyOf(first.leadId());
		Passed second = house(streetOf(home));
		String lead = second.leadId();
		String phoneOfSecond = recordPhone();
		acceptedEvidence(second, SECOND, phoneOfSecond);
		String own = proofInForce(lead);
		assertNotEquals(recordOfFirst, partyOf(lead));

		assertEquals("CASE_OPEN", createTarget(lead, null).body().path("status").asString());
		String caseId = jdbc.queryForObject("select id from inventory_duplicate_cases where intake_id = ?", String.class,
				intakeId(lead));
		JsonNode asked = caseOf(manager, caseId);
		assertEquals(List.of(true), List.of(asked.path("ownerSides").path(0).path("answerNeeded").asBoolean()), asked.toString());
		assertEquals(false, asked.path("ownerAnswerDue").asBoolean(true));

		ruledSame(caseId, SAME);
		assertEquals("CASE_ANSWERED", paperState(lead));
		assertSettled(caseId, own, manager, third);

		recorded(lead, SECOND, phoneOfSecond);
		assertEquals(recordOfFirst, partyOf(lead));
		accepted(admin, lead);
		assertForcedTo(lead, home);
		readyToLink(second, home);
		completed(lead);
		String bound = proofInForce(lead);
		assertEquals(bound, intakeRow(lead).get("proof_id"));
		for (Passed each : List.of(first, second)) {
			assertNotDisputed(each.leadId());
		}
		assertSettled(caseId, own, manager, third);

		answered(third, caseId, own, OTHER);
		JsonNode result = blockOk(leader, lead).path("readiness");
		assertEquals("[\"OWNER_NOT_CONFIRMED\"]", result.path("reasons").toString(), result.toString());
		assertEquals("[\"PROPERTY_STOP\"]", result.path("units").path(0).path("reasons").toString(), result.toString());
		assertDisputed(first.leadId());
		assertEquals("CASE_ANSWERED", paperState(lead));
		assertSettled(caseId, own, third, manager);

		answered(manager, caseId, own, SAME);
		assertNotDisputed(first.leadId());
		assertSettled(caseId, own, manager, third);

		recorded(lead, SECOND, phoneOfSecond);
		accepted(admin, lead);
		String again = proofInForce(lead);
		assertNotEquals(bound, again);
		SurveyApiTestSupport.ok(api.post(sale, base(lead) + "/restoration", Map.of("expectedVersion", versionOf(sale, lead))));

		for (Passed each : List.of(first, second)) {
			assertNotDisputed(each.leadId());
		}
		assertEquals(again, intakeRow(lead).get("proof_id"));
		assertEquals(recordOfFirst, proofRow(again).get("party_id"));
		assertEquals(List.of(SAME, OTHER, SAME), answersOf(caseId).stream().map(row -> row.get("answer")).toList());
	}

	/** After an answer the lead speaks for another landlord, and a checker sees which of its evidence is whose (PL-46). */
	@Test
	void context_otherEvidence_sameRecord() throws Exception {
		Asked asked = asked("Road Two Records");
		String lead = asked.leadId();
		String own = proofInForce(lead);
		ruledSame(asked.caseId(), SAME);
		recorded(lead, SECOND, (String) party(asked.record()).get("phone"));
		assertEquals(asked.home().record(), partyOf(lead));
		String bound = proofInForce(lead);
		assertEquals(Map.of(own, false), otherEvidence(lead));

		acceptedRightNow(admin, lead);
		corrected(manager, lead);

		assertEquals(Map.of(own, false, bound, true), otherEvidence(lead));
	}

	/** Whether the other evidence of the lead belongs to the landlord of what a checker reads now, by its id. */
	private Map<String, Boolean> otherEvidence(String leadId) throws Exception {
		Map<String, Boolean> sameRecord = new HashMap<>();
		for (JsonNode other : checkContextOk(admin, leadId).path("otherEvidence")) {
			assertTrue(other.path("sameRecord").isBoolean(), other.toString());
			sameRecord.put(other.path("proofId").asString(), other.path("sameRecord").asBoolean());
		}
		return sameRecord;
	}

	/** Until its check ends, nobody goes on in place of the winner: the correction is no withdrawal. */
	@Test
	void winnerCorrects_holdsLoser() throws Exception {
		Pair pair = decidedPair("Road Winner Corrects", OTHER);
		assertWaits(pair.waiting().leadId());

		paperOwners().correct(pair.winnerProof(), Instant.now());
		paperOwners().waiting(intakeId(pair.winner().leadId()), pair.winnerRecord());

		assertEquals("CHECK_REQUIRED", paperState(pair.winner().leadId()));
		assertWaits(pair.waiting().leadId());
	}

	/** The same through the command, and the winner goes on once somebody else has checked what the manager typed. */
	@Test
	void winnerCorrects_byCommand_holdsLoser() throws Exception {
		Pair pair = decidedPair("Road Winner Corrects Command", OTHER);

		corrected(manager, pair.winner().leadId());

		assertEquals("CHECK_REQUIRED", paperState(pair.winner().leadId()));
		assertWaits(pair.waiting().leadId());
		acceptedRightNow(admin, pair.winner().leadId());
		assertEquals("CHECKED", paperState(pair.winner().leadId()));
		assertWaits(pair.waiting().leadId());
	}
}
