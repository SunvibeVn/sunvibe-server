package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * SV-302: a manager ruled that the lead's earlier result is another asset, so no legal target is left and the gate asks
 * for reconciliation (property-create BR-20, D5-12: nothing lifts it). The gate reads the ruling from the cases of the
 * current row alone; these tests ask whether it survives the row. Needs Docker.
 */
class IntakeRuledOutResultPostgresTest extends IntakeApiTestBase {

	private static final String RECONCILIATION = "RECONCILIATION_REQUIRED";

	@Override
	String phonePrefix() {
		return "0968";
	}

	@Test
	void ruledOutResult_afterANewSurvey_stillNeedsReconciliation() throws Exception {
		Passed ruledOut = ruledOutLead();

		fixture.requalify(leader, ruledOut.checklistId(), "OTHER");
		fixture.revisit(leader, sale, ruledOut.leadId(), "WHOLE", "HOUSE", unique("A Third Survey"), "A1");

		assertNeedsReconciliation(ruledOut.leadId());
	}

	@Test
	void ruledOutResult_afterTheLeadIsClosed_stillNeedsReconciliation() throws Exception {
		Passed ruledOut = ruledOutLead();

		close(ruledOut.leadId());

		assertNeedsReconciliation(ruledOut.leadId());
	}

	private void assertNeedsReconciliation(String leadId) throws Exception {
		JsonNode block = blockOk(leader, leadId);
		assertTrue(reasons(block).contains(RECONCILIATION), block.path("gate").toString());
	}

	/** A completed house whose second survey was linked to the first result, which a manager then ruled out. */
	private Passed ruledOutLead() throws Exception {
		Passed first = house(unique("Ruled Out"));
		TestUser owner = owner();
		JsonNode result = createdHouse(first, owner);
		String propertyId = result.path("propertyId").asString();
		String unitId = result.path("units").path(0).path("unitId").asString();
		fixture.requalify(leader, first.checklistId(), "OTHER");
		Passed again = fixture.revisit(leader, sale, first.leadId(), "WHOLE", "HOUSE", unique("A Moved House"), "A1");
		checked(again, owner);
		SurveyApiTestSupport.ok(linkTarget(first.leadId(), propertyId, again.spaceIds(), List.of(unitId)));
		assertEquals("CASE_OPEN", blockOk(sale, first.leadId()).path("status").asString());
		String caseId = jdbc.queryForObject("select id from inventory_duplicate_cases where candidate_property_id = ?",
				String.class, propertyId);
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("outcome", "DIFFERENT_ASSET");
		body.put("basis", "Another house");
		body.put("expectedVersion", 0);
		SurveyApiTestSupport.ok(api.post(manager, CASES + "/" + caseId + "/decision", body));
		assertNeedsReconciliation(first.leadId());
		return again;
	}
}
