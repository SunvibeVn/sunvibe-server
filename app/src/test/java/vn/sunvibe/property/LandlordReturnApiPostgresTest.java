package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.property.core.application.usecase.intake.InventoryIntakeReadinessUseCase;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeUseCase;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * Every way a home of a landlord goes on after a stop, step by step through the commands (property-create paper-owner spec 4.7;
 * property-create BR-30). At each step the block of every lead and the reads of its units say the same. Needs Docker.
 */
class LandlordReturnApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Trở Lại";

	@Autowired
	private InventoryIntakeReadinessUseCase readiness;

	@Autowired
	private UnitIntakeUseCase unitIntakes;

	@Override
	String phonePrefix() {
		return "0791";
	}

	/** One home with the results of two leads. */
	private record Shared(String home, String phone, String first, String second) {
	}

	private Shared sharedHome(String text) throws Exception {
		String phone = recordPhone();
		Passed first = house(unique(text));
		String home = completedOnPaper(first, NAME, phone).path("propertyId").asString();
		Passed second = house(streetOf(home));
		acceptedEvidence(second, NAME, phone);
		readyToLink(second, home);
		completed(second.leadId());
		Shared shared = new Shared(home, phone, first.leadId(), second.leadId());
		assertGoesOn(shared, true, true);
		return shared;
	}

	private void assertGoesOn(boolean expected, String leadId) throws Exception {
		assertEquals(expected, usable(leadId), () -> "" + leadId);
		new UnitIntakeParity(unitIntakes, readiness, jdbc).check(leadId);
	}

	/** The leads of one home, those that stand still and those that go on; the units are asked with all of them. */
	private void assertGoOn(List<String> still, List<String> going) throws Exception {
		for (String leadId : still) {
			assertFalse(usable(leadId), leadId);
		}
		for (String leadId : going) {
			assertTrue(usable(leadId), leadId);
		}
		new UnitIntakeParity(unitIntakes, readiness, jdbc).check(Stream.of(still, going).flatMap(List::stream).toArray(String[]::new));
	}

	private void assertGoesOn(Shared shared, boolean first, boolean second) throws Exception {
		assertEquals(List.of(first, second), List.of(usable(shared.first()), usable(shared.second())));
		new UnitIntakeParity(unitIntakes, readiness, jdbc).check(shared.first(), shared.second());
	}

	/** Recorded again and checked now; the result of the lead is not restored yet. */
	private void checkedAgain(String leadId, String phone) throws Exception {
		recorded(leadId, NAME, phone);
		acceptedRightNow(manager, leadId);
	}

	/** Met now, about this stopped home of a landlord whose lead has no result yet; the landlord still wants it let. */
	private void checkedFor(String home, String leadId) throws Exception {
		Map<String, Object> body = with(meeting(checkContextOk(manager, leadId)), "contactedAt", Instant.now().toString());
		body.put("stoppedPropertyCode", homeCode(home));
		body.put("stillWantsAdvertising", true);
		SurveyApiTestSupport.ok(accept(manager, leadId, body));
	}

	@Test
	void withdrawal_otherLeads_resumeAtAcceptance() throws Exception {
		Shared shared = sharedHome("Return Others");

		homeWithdrawn(sale, shared.first());
		assertGoesOn(shared, false, false);
		assertTrue(blockOk(leader, shared.second()).path("readiness").toString().contains("PROPERTY_STOP"));
		recorded(shared.first(), NAME, shared.phone());
		assertGoesOn(shared, false, false);

		acceptedRightNow(manager, shared.first());

		assertGoesOn(shared, false, true);
		SurveyApiTestSupport.ok(sendRestoration(shared.first()));
		assertGoesOn(shared, true, true);
	}

	/**
	 * With the paper path on and off. While it is off the withdrawal, the check and the restoration go on, and only recording
	 * is closed: evidence that waits is never left behind, and no new one comes in (paper-owner spec 4.8).
	 */
	@Test
	void withdrawal_ownLead_restore() throws Exception {
		for (boolean on : List.of(true, false)) {
			String phone = recordPhone();
			Passed passed = house(unique("Return Own Lead " + on));
			completedOnPaper(passed, NAME, phone);
			String lead = passed.leadId();
			ports.paperPath(on);

			homeWithdrawn(sale, lead);

			assertGoesOn(false, lead);
			if (!on) {
				assertRefused(409, "OWNER_PATH_CLOSED", record(lead, NAME, phone));
				ports.paperPath(true);
			}
			recorded(lead, NAME, phone);
			ports.paperPath(on);
			acceptedRightNow(manager, lead);
			assertGoesOn(false, lead);
			SurveyApiTestSupport.ok(sendRestoration(lead));
			assertGoesOn(true, lead);
			ports.paperPath(true);
		}
	}

	/** The result still names the first evidence while newer evidence is accepted: a withdrawal then ends both. */
	@Test
	void withdrawal_afterEvidenceWasReplaced() throws Exception {
		Shared shared = sharedHome("Return Replaced");
		homeWithdrawn(sale, shared.first());
		checkedAgain(shared.first(), shared.phone());
		assertGoesOn(shared, false, true);

		homeWithdrawn(sale, shared.first());

		assertGoesOn(shared, false, false);
		assertRefused(409, "OWNER_PROOF_REQUIRED", sendRestoration(shared.first()));
		returned(shared.first(), NAME, shared.phone());
		assertGoesOn(shared, true, true);
	}

	@Test
	void closedLead_otherRestores() throws Exception {
		Shared shared = sharedHome("Return Closed Lead");
		homeWithdrawn(sale, shared.first());
		close(shared.first());
		assertGoesOn(shared, false, false);

		returned(shared.second(), NAME, shared.phone());

		assertGoesOn(shared, false, true);
	}

	@Test
	void newLead_linksAndCompletes() throws Exception {
		String phone = recordPhone();
		Passed before = house(unique("Return New Lead"));
		String home = completedOnPaper(before, NAME, phone).path("propertyId").asString();
		homeWithdrawn(sale, before.leadId());
		close(before.leadId());

		Passed after = house(streetOf(home));
		selected(after.leadId(), after.spaceIds());
		recorded(after.leadId(), NAME, phone);
		checkedFor(home, after.leadId());
		readyToLink(after, home);
		completed(after.leadId());

		assertEquals(home, intakeRow(after.leadId()).get("result_property_id"));
		assertGoOn(List.of(before.leadId()), List.of(after.leadId()));
	}

	@Test
	void bothWithdrawn_eachReturns() throws Exception {
		Shared shared = sharedHome("Return Both");
		homeWithdrawn(sale, shared.first());
		homeWithdrawn(sale, shared.second());
		assertGoesOn(shared, false, false);

		returned(shared.first(), NAME, shared.phone());
		assertGoesOn(shared, true, false);
		returned(shared.second(), NAME, shared.phone());
		assertGoesOn(shared, true, true);
	}

	/** The landlord said yes to one lead, and then stopped the home on the other: only a call after both counts. */
	@Test
	void callBeforeLatestStop_refused() throws Exception {
		Shared shared = sharedHome("Return Early Call");
		homeWithdrawn(sale, shared.first());
		Instant between = Instant.now();
		homeWithdrawn(sale, shared.second());
		recorded(shared.first(), NAME, shared.phone());
		Map<String, Object> early = with(meeting(checkContextOk(manager, shared.first())), "contactedAt", between.toString());

		assertNothingStored(400, "PAPER_CHECK_INCOMPLETE", shared.first(), () -> accept(manager, shared.first(), early), "contactedAt");

		assertGoesOn(shared, false, false);
		acceptedRightNow(manager, shared.first());
		SurveyApiTestSupport.ok(sendRestoration(shared.first()));
		assertGoesOn(shared, true, false);
	}

	/** Ready to complete on the same home when the landlord withdraws it on the other lead (PS-43 (d)). */
	@Test
	void checkedBeforeAnotherLeadsStop_recordsAgain() throws Exception {
		String phone = recordPhone();
		Passed before = house(unique("Return Checked Before"));
		String home = completedOnPaper(before, NAME, phone).path("propertyId").asString();
		Passed after = house(streetOf(home));
		acceptedEvidence(after, NAME, phone);
		readyToLink(after, home);
		assertPaperState("CHECKED", after.leadId());

		homeWithdrawn(sale, before.leadId());

		JsonNode preview = previewOk(after.leadId());
		assertEquals("PROPERTY_PAUSED", preview.path("landlord").path("state").asString());
		assertRefused(409, "OWNER_PROOF_REQUIRED", complete(sale, after.leadId(), versionOf(sale, after.leadId()),
				preview.path("previewHash").asString()));
		assertPaperState("PROPERTY_PAUSED", after.leadId());
		assertTrue(blockOk(sale, after.leadId()).path("takesEvidence").asBoolean());
		recorded(after.leadId(), NAME, phone);
		checkedFor(home, after.leadId());
		readyToLink(after, home);
		completed(after.leadId());
		assertGoOn(List.of(before.leadId()), List.of(after.leadId()));
	}

	/** The first three ways again when a manager corrected the paper instead (PS-43 (e)): nobody is asked about the home then. */
	@Test
	void afterCorrection_eachReturns() throws Exception {
		Shared closed = sharedHome("Return Corrected Closed");
		corrected(admin, closed.first());
		assertGoesOn(closed, false, false);
		close(closed.first());
		returned(closed.second(), NAME, closed.phone());
		assertGoesOn(closed, false, true);

		String phone = recordPhone();
		Passed before = house(unique("Return Corrected New Lead"));
		String home = completedOnPaper(before, NAME, phone).path("propertyId").asString();
		corrected(admin, before.leadId());
		close(before.leadId());
		Passed after = house(streetOf(home));
		selected(after.leadId(), after.spaceIds());
		recorded(after.leadId(), NAME, phone);
		acceptedRightNow(manager, after.leadId());
		readyToLink(after, home);
		completed(after.leadId());
		assertGoOn(List.of(before.leadId()), List.of(after.leadId()));

		Shared both = sharedHome("Return Corrected Both");
		corrected(admin, both.first());
		corrected(admin, both.second());
		assertGoesOn(both, false, false);
		acceptedRightNow(manager, both.first());
		assertGoesOn(both, false, false);
		SurveyApiTestSupport.ok(sendRestoration(both.first()));
		assertGoesOn(both, true, false);
		acceptedRightNow(manager, both.second());
		SurveyApiTestSupport.ok(sendRestoration(both.second()));
		assertGoesOn(both, true, true);
	}

	// ==================== the gate is stopped, a stop is not ====================

	/** A manager ruled on a later intake of the lead, which was given up since, that the home of its result is another one. */
	private void ruledOut(String leadId) {
		Map<String, Object> result = intakeRow(leadId);
		String later = ids.generateId();
		assertEquals(1, jdbc.update("insert into inventory_intakes select (jsonb_populate_record(i, jsonb_build_object('id', ?::text,"
				+ " 'intake_no', i.intake_no + 1, 'status', 'ABANDONED', 'result_property_id', null,"
				+ " 'proof_id', null, 'completed_at', null, 'completed_by_user_id', null, 'created_at', now(), 'updated_at', now()))).*"
				+ " from inventory_intakes i where i.id = ?", later, result.get("id")));
		String caseId = paperOwners().caseOpen(later, (String) result.get("result_property_id"), "ADDRESS");
		assertEquals(1, jdbc.update("update inventory_duplicate_cases set status = 'DECIDED', outcome = 'DIFFERENT_ASSET', basis ="
				+ " 'Checked both files', decided_by_user_id = ?, decided_at = now(), version = version + 1 where id = ?",
				manager.userId(), caseId));
	}

	/** Nothing goes on after such a ruling, and what the landlord says is still written down (property-create BR-20, BR-30). */
	@Test
	void ruledOut_gateCommandsRefused_stopsWork() throws Exception {
		String phone = recordPhone();
		Passed passed = house(unique("Return Ruled Out"));
		completedOnPaper(passed, NAME, phone);
		String lead = passed.leadId();
		String intake = intakeId(lead);
		String party = partyOf(lead);
		ruledOut(lead);
		assertEquals(Set.of("RECONCILIATION_REQUIRED"), reasons(blockOk(leader, lead)));

		homeWithdrawn(sale, lead);

		assertRefused(409, "INTAKE_GATE_FAILED", record(lead, NAME, phone));
		paperOwners().waiting(intake, party);
		assertRefused(409, "INTAKE_GATE_FAILED", accept(manager, lead, with(meeting(checkContextOk(manager, lead)), "contactedAt",
				Instant.now().toString())));
		String accepted = paperOwners().accepted(intake, party, Instant.now());
		assertRefused(409, "INTAKE_GATE_FAILED", sendRestoration(lead));
		assertRefused(409, "INTAKE_GATE_FAILED", correct(admin, lead,
				correction(accepted, (Long) party(party).get("version"), versionOf(leader, lead))));
		SurveyApiTestSupport.ok(changeContact(admin, lead,
				with(contact(accepted, "Nguyễn Thị Không Cổng", null), "deadEndConfirmed", true)));
		assertNotNull(party(party).get("recheck_since"));
		everyHomeStopped(leader, lead, accepted);
		homeWithdrawn(sale, lead);
		assertEquals("STOPPED", party(party).get("state"));
		assertEquals(2, withdrawalsOf(lead).size());
	}
}
