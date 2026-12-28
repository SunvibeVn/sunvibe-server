package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeViewer;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.LandlordReadUseCase;
import vn.sunvibe.property.core.application.usecase.intake.LandlordView;

/**
 * What a manager's read of a landlord costs as the landlord has more leads (property-create paper-owner spec 4.6, 5.2), counted
 * at the JDBC level on the calling thread. A context of its own ({@link StatementCounter.Config}). Needs Docker.
 */
@Import(StatementCounter.Config.class)
class LandlordReadStatementsPostgresTest extends LandlordApiTestBase {

	/** For each lead: the survey it stands on now, its phone, and whether that is a staff phone. Everything else is one read. */
	private static final long PER_LEAD = 3;

	@Autowired
	private StatementCounter counter;

	@Autowired
	private LandlordReadUseCase reads;

	@Override
	String phonePrefix() {
		return "0797";
	}

	@Test
	void landlord_whoCanStillCheck_statementCount() throws Exception {
		String three = leadOfALandlordWith(3);
		String nine = leadOfALandlordWith(9);
		statements(three, 3);

		long ofThree = statements(three, 3);
		long ofNine = statements(nine, 9);

		assertTrue(ofThree > 3 * PER_LEAD, "counted " + ofThree);
		assertEquals(6 * PER_LEAD, ofNine - ofThree);
	}

	private String leadOfALandlordWith(int leads) throws Exception {
		String record = paperOwners().record(recordPhone());
		String lead = null;
		for (int i = 0; i < leads; i++) {
			lead = selectedHouse("Counted Landlord").leadId();
			paperOwners().accepted(intakeId(lead), record, Instant.now());
		}
		return lead;
	}

	private long statements(String leadId, int leads) {
		LandlordView[] read = new LandlordView[1];
		long counted = counter.count(() -> read[0] = reads.read(leadId, actor(manager), null));
		assertEquals(leads, read[0].managed().change().leadNumbersLeft());
		return counted;
	}

	private static IntakeActor actor(TestUser user) {
		return new IntakeActor(new IntakeViewer(user.userId(), true), false, true, true);
	}
}
