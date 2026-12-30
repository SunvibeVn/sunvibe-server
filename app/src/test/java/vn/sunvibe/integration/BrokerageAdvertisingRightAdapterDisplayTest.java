package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import vn.sunvibe.brokerage.core.application.shared.external.property.UnitBasisFacts;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingPair;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingRightUseCase;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingRightView;
import vn.sunvibe.brokerage.core.application.usecase.AgreementStandingView;
import vn.sunvibe.brokerage.core.application.usecase.UnfinishedAgreementView;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitAgreementPair;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitDisplayFacts;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeView;

/**
 * Both halves of the display facts from one read of the units (SV-362; ADR-012 decision 2): property is asked once with each
 * unit once, brokerage judges from that answer as {@link PropertyUnitBasisAdapter} translates it, and listing gets the
 * units as {@link PropertyUnitInventoryAdapter} translates them. Only inside a snapshot: elsewhere the second read would
 * see a change the first one missed, so the call is refused before any read.
 */
class BrokerageAdvertisingRightAdapterDisplayTest {

	private static final Instant NOW = Instant.parse("2026-12-30T03:00:00Z");
	private static final List<UnitAgreementPair> PAIRS = List.of(new UnitAgreementPair("01UNITA", "01AGRA"),
			new UnitAgreementPair("01UNITB", "01AGRB"), new UnitAgreementPair("01UNITA", "01AGRC"));

	private final List<UnitIntakeView> views = List.of(
			new UnitIntakeView("01UNITA", "P101", "01PROP1", "OCCUPIED", List.of(
					new UnitIntakeView.IntakeEntry("01INT1", "USABLE", "01REV1", List.of("AVAILABILITY_DIFFERS")),
					new UnitIntakeView.IntakeEntry("01INT2", "SUSPENDED", "01REV2", List.of("UNIT_STOP")))),
			new UnitIntakeView("01UNITB", null, "01PROP2", "AVAILABLE", List.of()));
	private final List<String> calls = new ArrayList<>();
	private final List<Instant> instants = new ArrayList<>();
	private final BrokerageAdvertisingRightAdapter adapter = new BrokerageAdvertisingRightAdapter(new RecordingRights(),
			unitIds -> {
				calls.add("forUnits " + unitIds);
				return views;
			});

	@AfterEach
	void leaveTransaction() {
		transaction(false, null);
	}

	@Test
	void displayFacts_threePairsTwoUnits_oneUnitReadForBothHalves() {
		transaction(true, TransactionDefinition.ISOLATION_REPEATABLE_READ);

		UnitDisplayFacts facts = adapter.displayFacts(PAIRS, NOW);

		List<String> asked = List.copyOf(calls);
		assertAll(
				() -> assertEquals(List.of("forUnits [01UNITA, 01UNITB]", "answers [AdvertisingPair[unitId=01UNITA,"
						+ " agreementId=01AGRA], AdvertisingPair[unitId=01UNITB, agreementId=01AGRB],"
						+ " AdvertisingPair[unitId=01UNITA, agreementId=01AGRC]] "
						+ new PropertyUnitBasisAdapter(unitIds -> views, null).forUnits(List.of("01UNITA", "01UNITB"))), asked),
				() -> assertEquals(List.of("01AGRA true []", "01AGRB false [SUSPENDED]"), facts.reviews().stream()
						.map(review -> review.agreementId() + " " + review.allowed() + " " + review.reasonGroups()).toList()),
				() -> assertEquals(new PropertyUnitInventoryAdapter(unitIds -> views, null)
						.availability(List.of("01UNITA", "01UNITB")), facts.units()));
	}

	@Test
	void displayFacts_noPairs_noRead() {
		assertEquals(new UnitDisplayFacts(List.of(), List.of()), adapter.displayFacts(List.of(), NOW));
		assertEquals(List.of(), calls);
	}

	/** IN-2 (E05-S12 spec S12-D10): E05 judges the instant listing gave, whatever the read of the units took. */
	@Test
	void eachRead_instantGiven_passedOn() {
		transaction(true, TransactionDefinition.ISOLATION_REPEATABLE_READ);

		adapter.displayFacts(PAIRS, NOW);

		assertEquals(List.of(NOW), instants);
	}

	/**
	 * A transaction of the database's own isolation, one at READ COMMITTED, and the isolation asked for without a transaction
	 * (each statement would commit by itself): each refused before any read.
	 */
	@Test
	void displayFacts_outsideASnapshot_refusedBeforeAnyRead() {
		transaction(true, null);
		assertThrows(IllegalStateException.class, () -> adapter.displayFacts(PAIRS, NOW));
		transaction(true, TransactionDefinition.ISOLATION_READ_COMMITTED);
		assertThrows(IllegalStateException.class, () -> adapter.displayFacts(PAIRS, NOW));
		transaction(false, TransactionDefinition.ISOLATION_REPEATABLE_READ);
		assertThrows(IllegalStateException.class, () -> adapter.displayFacts(PAIRS, NOW));

		assertEquals(List.of(), calls);
	}

	private static void transaction(boolean active, Integer isolationOrNull) {
		TransactionSynchronizationManager.setActualTransactionActive(active);
		TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(isolationOrNull);
	}

	/** Records the pairs and the units it is given; the unit read of its own must not be used. */
	private final class RecordingRights implements AdvertisingRightUseCase {

		@Override
		public List<AdvertisingRightView> answers(Collection<AdvertisingPair> pairs, List<UnitBasisFacts> units, Instant now) {
			calls.add("answers " + pairs + " " + units);
			instants.add(now);
			return List.of(
					new AdvertisingRightView("01UNITA", "01AGRA", false, true, List.of(), null, null, true, false, null, null, null,
							null),
					new AdvertisingRightView("01UNITB", "01AGRB", false, false, List.of("SUSPENDED"), null, null, false, false,
							null, null, null, null));
		}

		@Override
		public List<AdvertisingRightView> answers(Collection<AdvertisingPair> pairs, Instant now) {
			throw new UnsupportedOperationException("it would read the units a second time");
		}

		@Override
		public List<UnfinishedAgreementView> unfinishedOf(Collection<String> unitIds, String transactionType) {
			throw new UnsupportedOperationException();
		}

		@Override
		public List<AgreementStandingView> standings(Collection<String> agreementIds, Instant now) {
			throw new UnsupportedOperationException();
		}

		@Override
		public Optional<AdvertisingRightView> answerUnderShareLock(AdvertisingPair pair, Instant now) {
			throw new UnsupportedOperationException();
		}
	}
}
