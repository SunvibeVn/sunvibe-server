package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * The assignee reads that a manager's answer ended their evidence, and nothing else about the case (property-create paper-owner
 * spec 5.3), with the switch on. Needs Docker.
 */
class CaseOwnerAnswerStateApiPostgresTest extends CaseAnswerApiTestBase {

	private static final String NAME = "Đỗ Thị Trạng Thái";

	@Override
	String phonePrefix() {
		return "0817";
	}

	/** The state in the block and in the landlord's answer, both read by the assignee. */
	private void assertState(String state, String leadId) throws Exception {
		assertEquals(state, blockOk(sale, leadId).path("paperOwner").path("state").asString());
		assertEquals(state, landlordOk(sale, leadId).path("state").asString());
	}

	/** The same with what the paper is, and without a word of who is on the other side. */
	private void assertCaseAnswered(String leadId, String caseId, List<String> hidden) throws Exception {
		assertState("CASE_ANSWERED", leadId);
		List<String> nowhere = new ArrayList<>(hidden);
		nowhere.addAll(List.of(caseId, "Record Holder", "Called both landlords", "Compared both files", SAME, OTHER));
		for (Result answer : List.of(api.get(sale, base(leadId)), landlord(sale, leadId))) {
			SurveyApiTestSupport.ok(answer);
			JsonNode paper = answer.body().has("paperOwner") ? answer.body().path("paperOwner") : answer.body();
			assertEquals("TITLE_CERTIFICATE", paper.path("documentType").asString(), answer.rawBody());
			assertEquals("2020-05-04", paper.path("documentDate").asString(), answer.rawBody());
			assertTrue(paper.path("refusalReason").isNull(), answer.rawBody());
			nowhere.forEach(text -> assertFalse(answer.rawBody().contains(text), text + " in " + answer.rawBody()));
		}
	}

	private List<String> sidesOf(Asked asked) {
		return List.of((String) party(asked.home().record()).get("phone"), (String) party(asked.record()).get("phone"),
				asked.home().record(), asked.record(), asked.home().leadId());
	}

	@Test
	void block_caseAnswered() throws Exception {
		Asked asked = asked("State Open");
		String own = proofInForce(asked.leadId());
		assertState("CHECKED", asked.leadId());
		ruledSame(asked.caseId(), SAME);
		assertCaseAnswered(asked.leadId(), asked.caseId(), sidesOf(asked));
		answered(admin, asked.caseId(), own, OTHER);
		assertCaseAnswered(asked.leadId(), asked.caseId(), sidesOf(asked));

		Asked result = asked("State Completed");
		String answeredAbout = proofInForce(result.leadId());
		ruledSame(result.caseId(), SAME);
		acceptedNow(result.leadId(), result.home().record());
		readyToLinkThere(result.waiting(), result.home().propertyId());
		completed(result.leadId());
		assertState("CHECKED", result.leadId());
		answered(admin, result.caseId(), answeredAbout, OTHER);
		assertEquals("COMPLETED", intakeRow(result.leadId()).get("status"));
		assertCaseAnswered(result.leadId(), result.caseId(), List.of((String) party(result.record()).get("phone"), result.record(),
				result.home().leadId()));
	}

	/** The correction let another case bind the intake, and that ended the evidence. */
	@Test
	void block_nextAnswerEndedIt_caseAnswered() throws Exception {
		Asked first = asked("State Next");
		String own = proofInForce(first.leadId());
		String secondCase = openCase(first.leadId(), home("State Next Second Home"));
		ruledSame(secondCase, OTHER);
		ruledSame(first.caseId(), SAME);
		answered(admin, secondCase, own, SAME);
		String again = acceptedNow(first.leadId(), first.record());
		assertState("CHECKED", first.leadId());

		answered(admin, first.caseId(), again, OTHER);

		assertCaseAnswered(first.leadId(), first.caseId(), sidesOf(first));
	}

	/** Evidence that no manager had accepted yet; the assignee still reads what they typed themselves. */
	@Test
	void block_waitingEvidenceEnded_caseAnswered() throws Exception {
		Asked asked = asked("State Waiting");
		String own = proofInForce(asked.leadId());
		ruledSame(asked.caseId(), SAME);
		String typed = recordPhone();
		paperOwners().waiting(intakeId(asked.leadId()), asked.home().record());
		jdbc.update("update inventory_owner_proofs set name_on_document = ?, typed_phone = ? where id = ?", NAME, typed,
				proofInForce(asked.leadId()));
		assertState("CHECK_REQUIRED", asked.leadId());

		answered(admin, asked.caseId(), own, OTHER);

		assertCaseAnswered(asked.leadId(), asked.caseId(), sidesOf(asked));
		assertEquals(NAME, landlordOk(sale, asked.leadId()).path("fullName").asString());
		assertEquals(typed, landlordOk(sale, asked.leadId()).path("phone").asString());
	}

	private void voidedAt(String proofId, Instant at) {
		jdbc.update("update inventory_owner_proofs set withdrawn_at = null, voided_at = ? where id = ?", Timestamp.from(at), proofId);
	}

	/** Only the time tells which command ended evidence: an answer about it proves nothing yet. */
	@Test
	void block_voidedAtAnotherTime_none() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Asked asked = asked("State Another Time");
		String proofId = proofInForce(asked.leadId());
		paper.ruledSame(asked.caseId(), null);
		paper.answered(asked.caseId(), proofId, asked.home().owner(), OTHER);
		Instant answeredAt = time(answersOf(asked.caseId()).getLast().get("answered_at"));

		voidedAt(proofId, answeredAt.plusNanos(1000));
		assertState("NONE", asked.leadId());
		voidedAt(proofId, answeredAt);
		assertState("CASE_ANSWERED", asked.leadId());
		paper.cancel(proofId, Instant.now());
		assertState("NONE", asked.leadId());
		paper.withdraw(proofId, Instant.now());
		assertState("WITHDRAWN", asked.leadId());
	}

	/** The answer was about the intake on the other side of the case, which this one won. */
	@Test
	void block_voidedAtTheTimeOfAnotherIntakesAnswer_none() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String winnerRecord = paper.record(recordPhone());
		Passed winner = waiting("State Winner", winnerRecord, 7200);
		Passed loser = waiting("State Loser", paper.record(recordPhone()), 7200);
		String caseId = paper.pairDecided(intakeId(loser.leadId()), intakeId(winner.leadId()));
		paper.answered(caseId, proofInForce(loser.leadId()), OwnerRef.party(winnerRecord), SAME);

		voidedAt(proofInForce(winner.leadId()), time(answersOf(caseId).getLast().get("answered_at")));

		assertState("NONE", winner.leadId());
	}

	@Test
	void block_afterNewEvidence_checkRequired() throws Exception {
		Asked asked = asked("State New Evidence");
		ruledSame(asked.caseId(), SAME);
		assertState("CASE_ANSWERED", asked.leadId());

		recorded(asked.leadId(), NAME, recordPhone());

		assertState("CHECK_REQUIRED", asked.leadId());
	}
}
