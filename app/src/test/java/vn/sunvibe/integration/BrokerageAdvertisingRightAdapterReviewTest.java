package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import vn.sunvibe.brokerage.core.application.shared.external.property.UnitBasisFacts;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingPair;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingRightUseCase;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingRightView;
import vn.sunvibe.brokerage.core.application.usecase.AgreementStandingView;
import vn.sunvibe.brokerage.core.application.usecase.UnfinishedAgreementView;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementTermsFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitAgreementPair;

/**
 * E05's published answer as the review reads it (listing-publish E06-S4 spec E06S4-D13; RV-15): one call of
 * {@code answers} for the one pair, every field copied as it is (codes as strings, terms translated as {@code terms}
 * translates them), nothing for a pair E05 does not answer. The fake of the use case is copied from
 * {@link BrokerageAdvertisingRightAdapterTermsTest}, which stays untouched. Pinned before listing-publish E06-S7c
 * (spec section 8.1), which keeps these two tests as they are and adds the tests of the set form {@code reviews}
 * (E06S7c-D7, LJ-19).
 */
class BrokerageAdvertisingRightAdapterReviewTest {

	private static final Instant NOW = Instant.parse("2026-12-30T03:00:00Z");

	private final FakeAdvertisingRights rights = new FakeAdvertisingRights();
	private final BrokerageAdvertisingRightAdapter adapter = new BrokerageAdvertisingRightAdapter(rights,
			unitIds -> {
				throw new UnsupportedOperationException("only the display facts read the units");
			});

	@Test
	void review_viewFieldsCopied() {
		AdvertisingRightView.Terms inEffect = new AdvertisingRightView.Terms(8_000_000L,
				new AdvertisingRightView.Deposit("MONTHS", 2, null), 6, 1, List.of(
				new AdvertisingRightView.MandatoryFee("Điện", "AMOUNT", 3_500L, "PER_KWH"),
				new AdvertisingRightView.MandatoryFee("Internet", "INCLUDED", null, null)));
		AdvertisingRightView.Terms pending = new AdvertisingRightView.Terms(9_500_000L,
				new AdvertisingRightView.Deposit("AMOUNT", null, 5_000_000L), 12, 3, List.of());
		rights.answers = List.of(new AdvertisingRightView("01UNITA", "01AGRA", false, false, List.of("OWNER", "SUSPENDED"),
				LocalDate.parse("2027-06-30"), null, true, false, inEffect, LocalDate.parse("2026-12-01"), null, pending));

		AdvertisingReviewFacts facts = adapter.review("01UNITA", "01AGRA", NOW).orElseThrow();

		assertEquals(new AdvertisingReviewFacts("01UNITA", "01AGRA", false, false, List.of("OWNER", "SUSPENDED"),
				LocalDate.parse("2027-06-30"), true, false,
				new AgreementTermsFacts.Terms(8_000_000L, "MONTHS", 2, null, 6, 1, List.of(
						new AgreementTermsFacts.Fee("Điện", "AMOUNT", 3_500L, "PER_KWH"),
						new AgreementTermsFacts.Fee("Internet", "INCLUDED", null, null))),
				LocalDate.parse("2026-12-01"),
				new AgreementTermsFacts.Terms(9_500_000L, "AMOUNT", null, 5_000_000L, 12, 3, List.of())), facts);
		assertEquals(List.of("answers [AdvertisingPair[unitId=01UNITA, agreementId=01AGRA]]"), rights.calls);
		assertEquals("AdvertisingReviewFacts[01UNITA, 01AGRA]", facts.toString());
		assertFalse(facts.toString().contains("OWNER"));
	}

	@Test
	void review_noView_empty() {
		rights.answers = List.of();

		assertEquals(Optional.empty(), adapter.review("01UNITA", "01AGRA", NOW));
		assertEquals(List.of("answers [AdvertisingPair[unitId=01UNITA, agreementId=01AGRA]]"), rights.calls);
	}

	/**
	 * listing-publish E06-S7c spec E06S7c-D7, LJ-19: one {@code answers} call holds the three pairs, and each view is
	 * copied as {@code review} copies it, in order.
	 */
	@Test
	void reviews_threePairs_oneSetCallViewsCopied() {
		List<AdvertisingRightView> views = List.of(
				new AdvertisingRightView("01UNITA", "01AGRA", false, true, List.of(), LocalDate.parse("2027-06-30"), null,
						true, false, new AdvertisingRightView.Terms(8_000_000L,
						new AdvertisingRightView.Deposit("MONTHS", 2, null), 6, 1, List.of(
						new AdvertisingRightView.MandatoryFee("Điện", "AMOUNT", 3_500L, "PER_KWH"))), null, null, null),
				new AdvertisingRightView("01UNITB", "01AGRB", true, false, List.of("ENDED"), null, null, false, false, null,
						null, null, null),
				new AdvertisingRightView("01UNITC", "01AGRC", false, false, List.of("OWNER", "SUSPENDED"), null, null,
						false, true, null, LocalDate.parse("2026-12-01"), null, new AdvertisingRightView.Terms(9_500_000L,
						new AdvertisingRightView.Deposit("AMOUNT", null, 5_000_000L), 12, 3, List.of())));
		rights.answers = views;
		List<AdvertisingReviewFacts> expected = views.stream().map(BrokerageAdvertisingRightAdapterReviewTest::reviewOf)
				.toList();

		List<AdvertisingReviewFacts> answer = adapter.reviews(List.of(new UnitAgreementPair("01UNITA", "01AGRA"),
				new UnitAgreementPair("01UNITB", "01AGRB"), new UnitAgreementPair("01UNITC", "01AGRC")), NOW);

		assertAll(
				() -> assertEquals(List.of("answers [AdvertisingPair[unitId=01UNITA, agreementId=01AGRA],"
						+ " AdvertisingPair[unitId=01UNITB, agreementId=01AGRB],"
						+ " AdvertisingPair[unitId=01UNITC, agreementId=01AGRC]]"), rights.calls),
				() -> assertEquals(expected, answer));
	}

	/** E06S7c-D7: an empty set makes no call and answers nothing, whatever E05 would answer. */
	@Test
	void reviews_empty_noCall() {
		rights.answers = List.of(new AdvertisingRightView("01UNITA", "01AGRA", false, true, List.of(), null, null, true,
				true, null, null, null, null));

		List<AdvertisingReviewFacts> answer = adapter.reviews(List.of(), NOW);

		assertAll(
				() -> assertEquals(List.of(), rights.calls, "no call"),
				() -> assertEquals(List.of(), answer, "empty answer"));
	}

	/** IN-2 (E05-S12 spec S12-D10): E05 judges the instant listing gave, for one pair and for a set. */
	@Test
	void eachRead_instantGiven_passedOn() {
		adapter.review("01UNITA", "01AGRA", NOW);
		adapter.reviews(List.of(new UnitAgreementPair("01UNITA", "01AGRA")), NOW.plusSeconds(1));

		assertEquals(List.of(NOW, NOW.plusSeconds(1)), rights.instants);
	}

	/** What {@code review} answers for the one view, through an adapter of its own. */
	private static AdvertisingReviewFacts reviewOf(AdvertisingRightView view) {
		FakeAdvertisingRights single = new FakeAdvertisingRights();
		single.answers = List.of(view);
		return new BrokerageAdvertisingRightAdapter(single, unitIds -> List.of())
				.review(view.unitId(), view.agreementId(), NOW).orElseThrow();
	}

	/** Records each call and answers what the test set; the unit read is not listing's and fails. */
	private static final class FakeAdvertisingRights implements AdvertisingRightUseCase {

		private final List<String> calls = new ArrayList<>();
		private final List<Instant> instants = new ArrayList<>();
		private List<AgreementStandingView> standings = List.of();
		private List<AdvertisingRightView> answers = List.of();
		private Optional<AdvertisingRightView> locked = Optional.empty();

		@Override
		public List<AdvertisingRightView> answers(Collection<AdvertisingPair> pairs, Instant now) {
			calls.add("answers " + pairs);
			instants.add(now);
			return answers;
		}

		@Override
		public List<UnfinishedAgreementView> unfinishedOf(Collection<String> unitIds, String transactionType) {
			throw new UnsupportedOperationException("listing reads by agreement, never by unit");
		}

		@Override
		public List<AdvertisingRightView> answers(Collection<AdvertisingPair> pairs, List<UnitBasisFacts> units, Instant now) {
			throw new UnsupportedOperationException();
		}

		@Override
		public List<AgreementStandingView> standings(Collection<String> agreementIds, Instant now) {
			calls.add("standings " + agreementIds);
			return standings;
		}

		@Override
		public Optional<AdvertisingRightView> answerUnderShareLock(AdvertisingPair pair, Instant now) {
			calls.add("answerUnderShareLock " + pair);
			return locked;
		}
	}
}
