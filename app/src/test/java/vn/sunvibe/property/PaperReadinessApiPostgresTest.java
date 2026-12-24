package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import vn.sunvibe.property.core.application.usecase.intake.IntakeBlockView;
import vn.sunvibe.property.core.application.usecase.intake.InventoryIntakeReadinessUseCase;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeUseCase;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;

/**
 * The readiness of results whose home a landlord record owns (property-create paper-owner spec 4.7, 4.9), read for one lead
 * and for a set of units. Needs Docker.
 */
class PaperReadinessApiPostgresTest extends IntakeApiTestBase {

	@Autowired
	private InventoryIntakeReadinessUseCase readiness;

	@Autowired
	private UnitIntakeUseCase unitIntakes;

	@Override
	String phonePrefix() {
		return "0835";
	}

	private UnitIntakeParity parity() {
		return new UnitIntakeParity(unitIntakes, readiness, jdbc);
	}

	/** The state and its reasons, then the reasons of the one unit of the lead's result. */
	private void assertRead(String leadId, String state, List<String> reasons, List<String> unitReasons) {
		IntakeBlockView.Readiness read = readiness.readiness(leadId);
		assertEquals(state, read.state(), read.toString());
		assertEquals(reasons, read.reasons(), read.toString());
		assertEquals(1, read.units().size(), read.toString());
		assertEquals(unitReasons, read.units().getFirst().reasons(), read.toString());
	}

	@Test
	void stoppedRecordBesideAUsersHome_onlyTheUsersIsUsable() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed ofRecord = house(unique("Paper Beside"));
		createdHouse(ofRecord, owner());
		String party = paper.record(recordPhone());
		paper.paperResult(ofRecord.leadId(), party, Instant.now().minusSeconds(3600));
		paper.stopAll(party);
		Passed ofUser = house(unique("User Beside"));
		createdHouse(ofUser, owner());

		parity().check(ofRecord.leadId(), ofUser.leadId());

		IntakeBlockView.Readiness closed = readiness.readiness(ofRecord.leadId());
		assertEquals("SUSPENDED", closed.state(), closed.toString());
		assertEquals(List.of("PROPERTY_STOP"), closed.units().getFirst().reasons(), closed.toString());
		assertFalse(closed.units().getFirst().usable());
		assertRead(ofUser.leadId(), "USABLE", List.of(), List.of());
	}
}
