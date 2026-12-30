package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import vn.sunvibe.brokerage.core.application.shared.external.property.UnitBasisFacts;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingPair;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingRightUseCase;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingRightView;
import vn.sunvibe.brokerage.core.application.usecase.AgreementStandingView;
import vn.sunvibe.brokerage.core.application.usecase.UnfinishedAgreementView;
import vn.sunvibe.brokerage.core.domain.model.agreement.TransactionType;

/**
 * Whether units have an unfinished agreement of any type (property-create paper-owner spec 7.5, PS-48): every transaction
 * type of brokerage is asked, a large set in groups, and a failure reads as yes.
 */
@ExtendWith(OutputCaptureExtension.class)
class BrokerageUnitAgreementAdapterTest {

	private static final String UNIT = "01UNIT00000000000000000001";

	private final RecordingRights rights = new RecordingRights();
	private final BrokerageUnitAgreementAdapter adapter = new BrokerageUnitAgreementAdapter(rights);

	@Test
	void anyUnfinished_eachTransactionType() {
		for (TransactionType type : TransactionType.values()) {
			rights.unfinished.clear();
			rights.unfinished.add(new UnfinishedAgreementView(UNIT, "01AGREEMENT", type.name()));

			assertTrue(adapter.anyUnfinished(Set.of(UNIT)), type.name());
		}
	}

	/** The adapter may not read brokerage's enum (ModuleBoundaryArchTest), so its own list is held to it here. */
	@Test
	void transactionTypes_sameAsBrokerage() {
		assertEquals(Arrays.stream(TransactionType.values()).map(TransactionType::name).toList(),
				BrokerageUnitAgreementAdapter.TRANSACTION_TYPES);
	}

	@Test
	void anyUnfinished_none_isNo() {
		rights.unfinished.add(new UnfinishedAgreementView("01UNIT00000000000000000002", "01AGREEMENT", "LONG_TERM_RENT"));

		assertFalse(adapter.anyUnfinished(Set.of(UNIT)));
		assertEquals(List.of(List.of(UNIT)), rights.calls);
	}

	@Test
	void anyUnfinished_251Units_asksInTwoGroups() {
		Set<String> units = new LinkedHashSet<>();
		for (int number = 0; number <= AdvertisingRightUseCase.MAX_PAIRS; number++) {
			units.add(String.format("01UNIT%020d", number));
		}
		String last = List.copyOf(units).getLast();

		assertFalse(adapter.anyUnfinished(units));
		assertEquals(List.of(AdvertisingRightUseCase.MAX_PAIRS, 1), rights.calls.stream().map(List::size).toList());
		assertEquals(List.copyOf(units), rights.calls.stream().flatMap(List::stream).toList());

		rights.unfinished.add(new UnfinishedAgreementView(last, "01AGREEMENT", "LONG_TERM_RENT"));
		assertTrue(adapter.anyUnfinished(units));
	}

	@Test
	void anyUnfinished_noUnits_isNoWithoutACall() {
		assertFalse(adapter.anyUnfinished(Set.of()));

		assertEquals(List.of(), rights.calls);
	}

	/** The one port that turns a failure into its closed answer (PL-23); the log names the exception, not its message. */
	@Test
	void anyUnfinished_providerFails_isYes(CapturedOutput output) {
		rights.failure = new IllegalStateException("no answer about " + UNIT);

		assertTrue(adapter.anyUnfinished(Set.of(UNIT)));

		assertTrue(output.getOut().contains("java.lang.IllegalStateException"), output.getOut());
		assertFalse(output.getOut().contains(UNIT), output.getOut());
	}

	/** Answers the stored agreements of the asked units and type, and records the units of each call. */
	private static final class RecordingRights implements AdvertisingRightUseCase {

		private final List<UnfinishedAgreementView> unfinished = new ArrayList<>();
		private final List<List<String>> calls = new ArrayList<>();
		private RuntimeException failure;

		@Override
		public List<UnfinishedAgreementView> unfinishedOf(Collection<String> unitIds, String transactionType) {
			calls.add(List.copyOf(unitIds));
			if (failure != null) {
				throw failure;
			}
			return unfinished.stream()
					.filter(view -> unitIds.contains(view.unitId()) && view.transactionType().equals(transactionType))
					.toList();
		}

		@Override
		public List<AdvertisingRightView> answers(Collection<AdvertisingPair> pairs, Instant now) {
			throw new UnsupportedOperationException();
		}

		@Override
		public List<AdvertisingRightView> answers(Collection<AdvertisingPair> pairs, List<UnitBasisFacts> units, Instant now) {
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
