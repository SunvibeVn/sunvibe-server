package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import vn.sunvibe.brokerage.core.application.shared.external.property.IntakeBasisFacts;
import vn.sunvibe.brokerage.core.application.shared.external.property.OwnerIdentityFacts;
import vn.sunvibe.brokerage.core.application.shared.external.property.PropertyOwnerFacts;
import vn.sunvibe.brokerage.core.application.shared.external.property.UnitBasisFacts;
import vn.sunvibe.property.core.application.usecase.intake.PropertyOwnerView;
import vn.sunvibe.property.core.application.usecase.intake.PropertyOwnershipView;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeView;

/**
 * The adapter answers brokerage's set reads of the units' bases and the properties' owners with property-service's
 * reads 1 and 1b, and only translates (E05-S6 spec S6-D17; ADR-009): the availability and the source revision, which
 * E05 does not compare, are dropped.
 */
class PropertyUnitBasisAdapterTest {

	private final List<String> calls = new ArrayList<>();

	private final PropertyUnitBasisAdapter adapter = new PropertyUnitBasisAdapter(unitIds -> {
		calls.add("forUnits " + unitIds);
		return List.of(new UnitIntakeView("U1", "P101", "PR1", "AVAILABLE", List.of(
				new UnitIntakeView.IntakeEntry("I1", "USABLE", "REV1", List.of("AVAILABILITY_DIFFERS", "UNIT_STOP")),
				new UnitIntakeView.IntakeEntry("I2", "SUSPENDED", "REV2", List.of()))),
				new UnitIntakeView("U2", null, "PR1", "RENTED", List.of()));
	}, propertyIds -> {
		calls.add("ownershipOf " + propertyIds);
		return List.of(new PropertyOwnershipView("PR1", "O1", List.of(
				new PropertyOwnershipView.Holding("O1", "OWNER", "UNVERIFIED", PropertyOwnerView.user("O1")),
				new PropertyOwnershipView.Holding("C1", "CO_OWNER", "VERIFIED", PropertyOwnerView.user("C1"))),
				PropertyOwnerView.user("O1")), new PropertyOwnershipView("PR2", null, List.of(), null));
	});

	@Test
	void forUnits_entriesTranslated_availabilityAndRevisionDropped() {
		List<UnitBasisFacts> facts = adapter.forUnits(List.of("U1", "U2"));

		assertEquals(List.of(new UnitBasisFacts("U1", "PR1", List.of(
						new UnitBasisFacts.Entry("I1", "USABLE", List.of("AVAILABILITY_DIFFERS", "UNIT_STOP")),
						new UnitBasisFacts.Entry("I2", "SUSPENDED", List.of()))),
				new UnitBasisFacts("U2", "PR1", List.of())), facts);
		assertEquals(List.of("forUnits [U1, U2]"), calls);
	}

	@Test
	void ownersOf_declaredOwnerAndHoldingsTranslated() {
		List<PropertyOwnerFacts> facts = adapter.ownersOf(List.of("PR1", "PR2"));

		assertEquals(List.of(new PropertyOwnerFacts("PR1", new OwnerIdentityFacts("USER", "O1"), List.of(
						new IntakeBasisFacts.Holding(new OwnerIdentityFacts("USER", "O1"), "OWNER", "UNVERIFIED"),
						new IntakeBasisFacts.Holding(new OwnerIdentityFacts("USER", "C1"), "CO_OWNER", "VERIFIED"))),
				new PropertyOwnerFacts("PR2", null, List.of())), facts);
		assertEquals(List.of("ownershipOf [PR1, PR2]"), calls);
	}

	/** OW-9 (E05-S12 spec S12-D3): a landlord record arrives as one, on the home and on its rows. */
	@Test
	void ownersOf_recordOwnerAndRows_typeAndIdCopied() {
		PropertyOwnerFacts facts = ownersOf(new PropertyOwnershipView("PR1", null, List.of(
				new PropertyOwnershipView.Holding(null, "OWNER", "VERIFIED", PropertyOwnerView.party("R")),
				new PropertyOwnershipView.Holding("C1", "CO_OWNER", "UNVERIFIED", PropertyOwnerView.user("C1"))),
				PropertyOwnerView.party("R")));

		assertEquals(new OwnerIdentityFacts("PARTY", "R"), facts.ownerOrNull());
		assertEquals(List.of(new IntakeBasisFacts.Holding(new OwnerIdentityFacts("PARTY", "R"), "OWNER", "VERIFIED"),
				new IntakeBasisFacts.Holding(new OwnerIdentityFacts("USER", "C1"), "CO_OWNER", "UNVERIFIED")), facts.holdings());
	}

	/** OW-9: an owner that property does not know, of the home or of a row, stays missing. */
	@Test
	void ownersOf_noOwner_missing() {
		PropertyOwnerFacts facts = ownersOf(new PropertyOwnershipView("PR1", null,
				List.of(new PropertyOwnershipView.Holding(null, "OWNER", "VERIFIED", null)), null));

		assertNull(facts.ownerOrNull());
		assertEquals(List.of(new IntakeBasisFacts.Holding(null, "OWNER", "VERIFIED")), facts.holdings());
	}

	/** The facts brokerage gets of a property that property-service publishes like this. */
	private static PropertyOwnerFacts ownersOf(PropertyOwnershipView published) {
		return new PropertyUnitBasisAdapter(unitIds -> List.of(), propertyIds -> List.of(published))
				.ownersOf(List.of(published.propertyId())).getFirst();
	}
}
