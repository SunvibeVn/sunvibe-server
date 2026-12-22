package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.domain.policy.intake.AddressNormalizer;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * SV-302: a manager ruled that the lead's earlier result is another asset, so no legal target is left and the gate asks
 * for reconciliation (property-create BR-20, D5-12: nothing lifts it). The ruling counts from any intake made after the
 * result; the first tests hold that, the pins hold what must not stop the gate. Needs Docker.
 */
class IntakeRuledOutResultPostgresTest extends IntakeApiTestBase {

	private static final String RECONCILIATION = "RECONCILIATION_REQUIRED";
	private static final String WARD_NAME = "Hải Châu";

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
		assertTrue(reasons(blockOk(leader, ruledOut.leadId())).contains("NOT_QUALIFIED"));
	}

	/** The state of the ruled row does not matter: an exit from it lifts nothing. */
	@Test
	void ruledOutResult_onAnAbandonedRow_stillNeedsReconciliation() throws Exception {
		Passed ruledOut = ruledOutLead();

		assertEquals(1, jdbc.update("update inventory_intakes set status = 'ABANDONED' where id ="
				+ " (select intake_id from inventory_duplicate_cases where id = ?)", latestCase(ruledOut.leadId())));

		assertNeedsReconciliation(ruledOut.leadId());
	}

	// ==================== Pins: what does not stop the gate ====================

	@Test
	void closedLead_withoutARuling_isOnlyNotQualified() throws Exception {
		Passed first = house(unique("Closed Unruled"));
		createdHouse(first, owner());

		close(first.leadId());

		JsonNode block = blockOk(leader, first.leadId());
		assertTrue(reasons(block).contains("NOT_QUALIFIED"), block.path("gate").toString());
		assertNoReconciliation(first.leadId());
	}

	@Test
	void noRuling_afterANewSurvey_isReady() throws Exception {
		Passed first = house(unique("Never Ruled"));
		createdHouse(first, owner());

		surveyedAgain(first, unique("Never Ruled Again"));

		assertReady(first.leadId());
	}

	/** A create that hits another property: the ruling frees the create and says nothing about its own result. */
	@Test
	void rulingOnAnotherProperty_afterANewSurvey_isReady() throws Exception {
		String street = unique("Two Houses");
		seeded(street, owner().userId());
		Passed first = house(street);
		TestUser owner = owner();
		checked(first, owner);
		SurveyApiTestSupport.ok(createTarget(first.leadId(), null));
		decided(first.leadId(), "DIFFERENT_ASSET");
		SurveyApiTestSupport.ok(createTarget(first.leadId(), null));
		available(first.leadId(), first.spaceIds(), "VACANT");
		completed(first.leadId());

		surveyedAgain(first, unique("Two Houses Again"));

		assertReady(first.leadId());
	}

	/** A ruling on a later row counts only when it names the property of the result. */
	@Test
	void rulingOnALaterRow_againstAnotherProperty_doesNotStop() throws Exception {
		Passed ruledOut = ruledOutLead();
		String another = seeded(unique("Another Property"), owner().userId());

		assertEquals(1, jdbc.update("update inventory_duplicate_cases set candidate_property_id = ? where id = ?", another,
				latestCase(ruledOut.leadId())));

		assertNoReconciliation(ruledOut.leadId());
	}

	/**
	 * S-11 gives the stop to a pair that names a property. A pair between two intakes does not stop the gate, also when its
	 * other side completed on that property. No API call makes a pair inside one lead: the row only has the shape.
	 */
	@Test
	void rulingBetweenTwoIntakes_doesNotStop() throws Exception {
		Passed ruledOut = ruledOutLead();
		String completedRow = jdbc.queryForObject("select id from inventory_intakes where lead_id = ? and status = 'COMPLETED'",
				String.class, ruledOut.leadId());

		assertEquals(1, jdbc.update("update inventory_duplicate_cases set candidate_property_id = null,"
				+ " candidate_intake_id = ?, candidate_scope_hash = scope_hash, signal = 'INTAKE', pair_key = 'I:test:' || id"
				+ " where id = ?", completedRow, latestCase(ruledOut.leadId())));

		assertNoReconciliation(ruledOut.leadId());
	}

	/** A LINK_PLACE case on the earlier result that ends in SAME_ASSET is no ruling against it. */
	@Test
	void linkPlaceCaseRuledTheSameAsset_afterANewSurvey_isReady() throws Exception {
		Passed first = house(unique("Same House"));
		TestUser owner = owner();
		JsonNode result = createdHouse(first, owner);
		String propertyId = result.path("propertyId").asString();
		Passed again = surveyedAgain(first, unique("Same House Typed Twice"));
		checked(again, owner);
		SurveyApiTestSupport.ok(linkTarget(first.leadId(), propertyId, again.spaceIds(), List.of(unitOf(propertyId))));
		assertEquals("CASE_OPEN", blockOk(sale, first.leadId()).path("status").asString());
		assertReady(first.leadId());
		decided(first.leadId(), "SAME_ASSET");

		surveyedAgain(again, unique("Same House Third"));

		assertReady(first.leadId());
	}

	/**
	 * S-22 and S-26: a ruling binds its own intake and scope (property-create intake spec 4.7). Here
	 * the property was ruled out before it was the lead's result, a later intake linked to it at a matching place, and LINK
	 * to it works again at the next survey.
	 */
	@Test
	void propertyRuledOutBeforeItWasTheResult_afterANewSurvey_isReady() throws Exception {
		TestUser owner = owner();
		Passed second = resultRuledOutBefore(owner);
		String leadId = second.leadId();
		assertReady(leadId);
		String propertyId = jdbc.queryForObject("select result_property_id from inventory_intakes where lead_id = ?"
				+ " and status = 'COMPLETED'", String.class, leadId);
		String street = jdbc.queryForObject("select street from properties where id = ?", String.class, propertyId);

		Passed third = surveyedAgain(second, street);

		assertReady(leadId);
		checked(third, owner);
		SurveyApiTestSupport.ok(linkTarget(leadId, propertyId, third.spaceIds(), List.of(unitOf(propertyId))));
	}

	/**
	 * A row can carry a ruling from before it completed, on an earlier scope (S-22). It came before the result, so it does
	 * not rule the result out. The ruling of an earlier row is moved to the completed one: it keeps its own old scope.
	 */
	@Test
	void rulingOnAnEarlierScopeOfTheCompletedRow_afterANewSurvey_isReady() throws Exception {
		Passed second = resultRuledOutBefore(owner());
		String leadId = second.leadId();
		String completedRow = jdbc.queryForObject("select id from inventory_intakes where lead_id = ? and status = 'COMPLETED'",
				String.class, leadId);
		assertEquals(1, jdbc.update("update inventory_duplicate_cases set intake_id = ? where id = ?", completedRow,
				latestCase(leadId)));

		surveyedAgain(second, unique("After The Old Scope"));

		assertReady(leadId);
	}

	/** No ruling can be made on a completed row: its open case reads closed (property-create intake spec 4.10). */
	@Test
	void openCaseOfACompletedRow_takesNoRuling() throws Exception {
		String street = unique("Completed Row");
		seeded(street, owner().userId());
		Passed first = house(street);
		checked(first, owner());
		SurveyApiTestSupport.ok(createTarget(first.leadId(), null));
		decided(first.leadId(), "DIFFERENT_ASSET");
		SurveyApiTestSupport.ok(createTarget(first.leadId(), null));
		available(first.leadId(), first.spaceIds(), "VACANT");
		completed(first.leadId());
		String caseId = latestCase(first.leadId());
		jdbc.update("update inventory_duplicate_cases set status = 'OPEN', outcome = null, basis = null,"
				+ " decided_by_user_id = null, decided_at = null, version = 0 where id = ?", caseId);

		assertRefused(409, "INTAKE_STATE", ruled(caseId, "DIFFERENT_ASSET"));
	}

	// ==================== Helpers ====================

	/** Row 1 linked to a property and a manager ruled it out; row 2, at that property's address, linked to it and completed. */
	private Passed resultRuledOutBefore(TestUser owner) throws Exception {
		String street = unique("Later The Result");
		String propertyId = seeded(street, owner.userId());
		Passed first = house(unique("Wrong Address"));
		checked(first, owner);
		SurveyApiTestSupport.ok(linkTarget(first.leadId(), propertyId, first.spaceIds(), List.of(unitOf(propertyId))));
		decided(first.leadId(), "DIFFERENT_ASSET");
		Passed second = surveyedAgain(first, street);
		checked(second, owner);
		SurveyApiTestSupport.ok(linkTarget(first.leadId(), propertyId, second.spaceIds(), List.of(unitOf(propertyId))));
		available(first.leadId(), second.spaceIds(), "VACANT");
		assertEquals(propertyId, completed(first.leadId()).path("propertyId").asString());
		return second;
	}

	private Passed surveyedAgain(Passed before, String street) throws Exception {
		fixture.requalify(leader, before.checklistId(), "OTHER");
		return fixture.revisit(leader, sale, before.leadId(), "WHOLE", "HOUSE", street, "A1");
	}

	private void assertReady(String leadId) throws Exception {
		JsonNode gate = blockOk(leader, leadId).path("gate");
		assertTrue(gate.path("ready").asBoolean(), gate.toString());
	}

	private void assertNoReconciliation(String leadId) throws Exception {
		JsonNode block = blockOk(leader, leadId);
		assertFalse(reasons(block).contains(RECONCILIATION), block.path("gate").toString());
	}

	/** A property at this address, with an ownership row and one unit. */
	private String seeded(String address, String ownerId) {
		String id = property(ownerId, WARD, WARD_NAME, address, "HOUSE", AddressNormalizer.normalize(address));
		ownership(id, ownerId);
		unit(id, "U1", "AVAILABLE");
		return id;
	}

	private String unitOf(String propertyId) {
		return jdbc.queryForObject("select id from units where property_id = ?", String.class, propertyId);
	}

	/** A manager's ruling on the lead's latest case. */
	private void decided(String leadId, String outcome) throws Exception {
		SurveyApiTestSupport.ok(ruled(latestCase(leadId), outcome));
	}

	private String latestCase(String leadId) {
		return jdbc.queryForObject("select c.id from inventory_duplicate_cases c join inventory_intakes i on i.id = c.intake_id"
				+ " where i.lead_id = ? order by c.created_at desc, c.id desc limit 1", String.class, leadId);
	}

	private Result ruled(String caseId, String outcome) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("outcome", outcome);
		body.put("basis", "Checked both files");
		body.put("expectedVersion", 0);
		return api.post(manager, CASES + "/" + caseId + "/decision", body);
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
		decided(first.leadId(), "DIFFERENT_ASSET");
		assertNeedsReconciliation(first.leadId());
		return again;
	}
}
