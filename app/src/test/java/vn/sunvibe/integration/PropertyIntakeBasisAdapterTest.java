package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import vn.sunvibe.brokerage.core.application.shared.external.property.IntakeBasisFacts;
import vn.sunvibe.brokerage.core.application.shared.external.property.OwnerIdentityFacts;
import vn.sunvibe.property.core.application.usecase.intake.CompletedIntakeUseCase;
import vn.sunvibe.property.core.application.usecase.intake.CompletedIntakeView;
import vn.sunvibe.property.core.application.usecase.intake.CompletedIntakeView.OwnershipHolding;
import vn.sunvibe.property.core.application.usecase.intake.IntakeBlockView;
import vn.sunvibe.property.core.application.usecase.intake.PropertyOwnerView;

/** The adapter only copies property-service's completed intake into brokerage's terms (E05-S1 spec 5.5, ADR-009). */
class PropertyIntakeBasisAdapterTest {

	private static final IntakeBlockView.Readiness READINESS = new IntakeBlockView.Readiness("USABLE", List.of(),
			"01REVISION", List.of(new IntakeBlockView.ReadinessUnit("01UNIT1", "P101", true, List.of()),
					new IntakeBlockView.ReadinessUnit("01UNIT2", null, false, List.of("PROPERTY_STOP", "UNIT_STOP"))),
			List.of("AGREEMENT"));
	private static final CompletedIntakeView VIEW = new CompletedIntakeView("01INTAKE", "01PROPERTY", READINESS, "O",
			List.of(new OwnershipHolding("O", "OWNER", "VERIFIED", PropertyOwnerView.user("O")),
					new OwnershipHolding("X", "CO_OWNER", "UNVERIFIED", PropertyOwnerView.user("X"))), PropertyOwnerView.user("O"));

	private final List<String> calls = new ArrayList<>();

	/** Answers this view to either read and writes down which one was asked. */
	private PropertyIntakeBasisAdapter adapter(Optional<CompletedIntakeView> view) {
		return new PropertyIntakeBasisAdapter(new CompletedIntakeUseCase() {
			@Override
			public Optional<CompletedIntakeView> latest(String leadId) {
				calls.add("latest " + leadId);
				return view;
			}

			@Override
			public Optional<CompletedIntakeView> latestToShow(String leadId) {
				calls.add("to show " + leadId);
				return view;
			}
		});
	}

	/** A command locks rows before it asks, so each of the two reads has to reach its own one. */
	@Test
	void latestBasis_mapsEveryField() {
		PropertyIntakeBasisAdapter adapter = adapter(Optional.of(VIEW));

		IntakeBasisFacts basis = adapter.latestBasis("01LEAD").orElseThrow();

		assertEquals(new IntakeBasisFacts("01INTAKE", "01PROPERTY", "USABLE",
				List.of(new IntakeBasisFacts.Unit("01UNIT1", "P101", List.of()),
						new IntakeBasisFacts.Unit("01UNIT2", null, List.of("PROPERTY_STOP", "UNIT_STOP"))),
				new OwnerIdentityFacts("USER", "O"),
				List.of(new IntakeBasisFacts.Holding(new OwnerIdentityFacts("USER", "O"), "OWNER", "VERIFIED"),
						new IntakeBasisFacts.Holding(new OwnerIdentityFacts("USER", "X"), "CO_OWNER", "UNVERIFIED"))), basis);
		assertEquals(basis, adapter.latestBasisToShow("01LEAD").orElseThrow());
		assertEquals(List.of("latest 01LEAD", "to show 01LEAD"), calls);
	}

	/** OW-9 (E05-S12 spec S12-D3): a landlord record arrives as one, on the home and on its rows, in either read. */
	@Test
	void latestBasis_recordOwnerAndRows_typeAndIdCopied() {
		PropertyIntakeBasisAdapter adapter = adapter(Optional.of(new CompletedIntakeView("01INTAKE", "01PROPERTY", READINESS,
				null, List.of(new OwnershipHolding(null, "OWNER", "VERIFIED", PropertyOwnerView.party("R")),
						new OwnershipHolding("X", "CO_OWNER", "UNVERIFIED", PropertyOwnerView.user("X"))),
				PropertyOwnerView.party("R"))));

		IntakeBasisFacts basis = adapter.latestBasis("01LEAD").orElseThrow();

		assertEquals(new OwnerIdentityFacts("PARTY", "R"), basis.ownerOrNull());
		assertEquals(List.of(new IntakeBasisFacts.Holding(new OwnerIdentityFacts("PARTY", "R"), "OWNER", "VERIFIED"),
				new IntakeBasisFacts.Holding(new OwnerIdentityFacts("USER", "X"), "CO_OWNER", "UNVERIFIED")), basis.holdings());
		assertEquals(basis, adapter.latestBasisToShow("01LEAD").orElseThrow());
	}

	/** OW-9: an owner that property does not know, of the home or of a row, stays missing. */
	@Test
	void latestBasis_noOwner_missing() {
		IntakeBasisFacts basis = adapter(Optional.of(new CompletedIntakeView("01INTAKE", "01PROPERTY", READINESS, null,
				List.of(new OwnershipHolding(null, "OWNER", "VERIFIED", null)), null))).latestBasis("01LEAD").orElseThrow();

		assertNull(basis.ownerOrNull());
		assertEquals(List.of(new IntakeBasisFacts.Holding(null, "OWNER", "VERIFIED")), basis.holdings());
	}

	@Test
	void latestBasis_none_empty() {
		PropertyIntakeBasisAdapter adapter = adapter(Optional.empty());

		assertTrue(adapter.latestBasis("01LEAD").isEmpty());
		assertTrue(adapter.latestBasisToShow("01LEAD").isEmpty());
	}
}
