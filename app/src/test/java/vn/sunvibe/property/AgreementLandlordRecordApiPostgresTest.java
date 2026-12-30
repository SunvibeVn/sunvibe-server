package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingRightView;

/**
 * The agreement of a home whose landlord is a landlord record, over HTTP on PostgreSQL (brokerage-agreement US-1 AC-1,
 * AC-2; US-2 AC-2, AC-4, AC-5; US-3 AC-4; US-4 AC-4; BR-3, BR-4, BR-12, BR-17, E-2, E-5; E05-S12 spec section 7.3).
 * Needs Docker.
 */
class AgreementLandlordRecordApiPostgresTest extends AgreementStopApiTestBase {

	@Override
	String phonePrefix() {
		return "0377";
	}

	/**
	 * RE-1, RE-2: the home of a record is eligible, its agreement goes through every step on paper to its activation, both
	 * forms of the advertising answer allow it, and its row names the record and no account.
	 */
	@Test
	void recordHome_draftToAdvertising_everyStepAccepted() throws Exception {
		RecordHome home = recordHomeCompleted(paperOwners().record(recordPhone()));

		Result view = eligibilityView(home.chain().leadId());
		assertEquals(200, view.status(), view.rawBody());
		assertEquals(1, view.body().path("units").size(), view.rawBody());
		JsonNode unit = view.body().path("units").path(0);
		assertEquals("true []", unit.path("eligible").asBoolean() + " " + unit.path("reasonGroups"), view.rawBody());

		Chain chain = landlordPlaces(home.chain(), (place, at, call) -> { });

		JsonNode advertising = detail(sale, chain.agreementId()).path("advertising");
		assertTrue(advertising.path("allowed").asBoolean(), advertising.toString());
		AdvertisingRightView published = answer(chain);
		assertTrue(published.allowed(), published.toString());
		assertEquals(List.of(), published.reasonGroups());
		Map<String, Object> row = agreementRow(chain.agreementId());
		assertEquals(home.partyId(), row.get("owner_party_id"));
		assertNull(row.get("owner_user_id"));
	}
}
