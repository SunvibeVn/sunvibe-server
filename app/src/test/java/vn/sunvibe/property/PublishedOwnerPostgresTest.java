package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.application.usecase.intake.CompletedIntakeUseCase;
import vn.sunvibe.property.core.application.usecase.intake.CompletedIntakeView;
import vn.sunvibe.property.core.application.usecase.intake.PropertyOwnerView;
import vn.sunvibe.property.core.application.usecase.intake.PropertyOwnershipUseCase;
import vn.sunvibe.property.core.application.usecase.intake.PropertyOwnershipView;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;

/**
 * The owner of a home as property-service publishes it (property-create paper-owner spec 7.5): its type and id, on the home and
 * on each holding, beside the user id of today. Needs Docker.
 */
class PublishedOwnerPostgresTest extends IntakeApiTestBase {

	@Autowired
	private CompletedIntakeUseCase completedIntakes;

	@Autowired
	private PropertyOwnershipUseCase ownership;

	@Override
	String phonePrefix() {
		return "0837";
	}

	private record Home(String leadId, String propertyId, String ownerId) {
	}

	private Home usersHome(String text) throws Exception {
		Passed passed = house(unique(text));
		TestUser owner = owner();
		return new Home(passed.leadId(), createdHouse(passed, owner).path("propertyId").asString(), owner.userId());
	}

	/** The same as {@link #usersHome}, then a landlord record owns it. */
	private Home recordsHome(String text) throws Exception {
		Home home = usersHome(text);
		String party = paperOwners().record(recordPhone());
		paperOwners().paperResult(home.leadId(), party, Instant.now().minusSeconds(3600));
		return new Home(home.leadId(), home.propertyId(), party);
	}

	private PropertyOwnershipView ownershipOf(Home home) {
		return ownership.ownershipOf(List.of(home.propertyId())).getFirst();
	}

	/** Brokerage reads the same views: the home of a record may get an agreement (brokerage-agreement BR-4). */
	private void assertEligible(Home home) throws Exception {
		Result answer = api.get(sale, LEADS + "/" + home.leadId() + "/brokerage-eligibility");
		assertEquals(200, answer.status(), answer.rawBody());
		assertEquals(1, answer.body().path("units").size(), answer.rawBody());
		JsonNode unit = answer.body().path("units").get(0);
		assertTrue(unit.path("eligible").asBoolean(), answer.rawBody());
		assertEquals("[]", unit.path("reasonGroups").toString(), answer.rawBody());
	}

	@Test
	void ownersOf_recordsHome_partyAndNullUserId() throws Exception {
		Home home = recordsHome("Owners Record");

		PropertyOwnershipView view = ownershipOf(home);

		assertNull(view.ownerIdOrNull());
		assertEquals(PropertyOwnerView.party(home.ownerId()), view.ownerOrNull());
		assertEquals(List.of(new PropertyOwnershipView.Holding(null, "OWNER", "VERIFIED", PropertyOwnerView.party(home.ownerId()))),
				view.holdings());
		assertEligible(home);
	}

	@Test
	void latestCompleted_recordsHome_partyAndNullUserId() throws Exception {
		Home home = recordsHome("Latest Record");

		CompletedIntakeView view = completedIntakes.latest(home.leadId()).orElseThrow();

		assertNull(view.ownerIdOrNull());
		assertEquals(PropertyOwnerView.party(home.ownerId()), view.ownerOrNull());
		assertEquals(List.of(new CompletedIntakeView.OwnershipHolding(null, "OWNER", "VERIFIED",
				PropertyOwnerView.party(home.ownerId()))), view.holdings());
		assertEligible(home);
	}

	@Test
	void usersHome_userInBothForms() throws Exception {
		Home home = usersHome("Both Forms");
		PropertyOwnerView user = PropertyOwnerView.user(home.ownerId());

		PropertyOwnershipView owners = ownershipOf(home);
		CompletedIntakeView latest = completedIntakes.latest(home.leadId()).orElseThrow();

		assertEquals(home.ownerId(), owners.ownerIdOrNull());
		assertEquals(user, owners.ownerOrNull());
		assertEquals(List.of(new PropertyOwnershipView.Holding(home.ownerId(), "OWNER", "UNVERIFIED", user)), owners.holdings());
		assertEquals(home.ownerId(), latest.ownerIdOrNull());
		assertEquals(user, latest.ownerOrNull());
		assertEquals(List.of(new CompletedIntakeView.OwnershipHolding(home.ownerId(), "OWNER", "UNVERIFIED", user)),
				latest.holdings());
	}

	@Test
	void unknownOwner_null() throws Exception {
		Home ended = recordsHome("Unknown Ended");
		jdbc.update("update property_ownerships set valid_from = ?, valid_to = ? where property_id = ?", LocalDate.of(2026, 1, 1),
				today().minusDays(1), ended.propertyId());
		assertNull(ownershipOf(ended).ownerOrNull());
		assertNull(completedIntakes.latest(ended.leadId()).orElseThrow().ownerOrNull());

		Home coOwned = recordsHome("Unknown Relation");
		jdbc.update("update property_ownerships set relation_type = 'CO_OWNER' where property_id = ?", coOwned.propertyId());
		assertNull(ownershipOf(coOwned).ownerOrNull(), "only an OWNER row names the owner");
		assertEquals(PropertyOwnerView.party(coOwned.ownerId()), ownershipOf(coOwned).holdings().getFirst().owner());
		assertNull(completedIntakes.latest(coOwned.leadId()).orElseThrow().ownerOrNull());
	}

	@Test
	void toString_hidesOwnersAndHoldings() throws Exception {
		for (Home home : List.of(recordsHome("Text Record"), usersHome("Text User"))) {
			PropertyOwnershipView owners = ownershipOf(home);
			CompletedIntakeView latest = completedIntakes.latest(home.leadId()).orElseThrow();
			for (Object view : List.of(owners, owners.holdings().getFirst(), latest, latest.holdings().getFirst(),
					latest.holdings().getFirst().owner())) {
				assertFalse(view.toString().contains(home.ownerId()), view.toString());
			}
			assertFalse(latest.toString().contains("OwnershipHolding"), latest.toString());
			assertTrue(latest.toString().contains(home.propertyId()), latest.toString());
			assertTrue(PropertyOwnerView.party("01RECORD").toString().contains("PARTY"));
		}
	}
}
