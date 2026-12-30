package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.integration.BrokerageAdvertisingRightAdapter;
import vn.sunvibe.integration.PropertyWardCatalogAdapter;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingAnswerFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementTermsFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitAgreementPair;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitDisplayFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.application.shared.external.property.WardCatalogPort;
import vn.sunvibe.listing.core.application.shared.external.property.WardFacts;

/**
 * The public read fails closed (listing-publish E06-S7 spec E06S7-D5; criterion PB-26; ADR-012 "an error of a port
 * answers 500, never visible"): for a listing whose conditions all hold, each cause in turn answers 500 INTERNAL_ERROR
 * with {@code Cache-Control: no-store} and the error envelope only, naming no code or value of the cause, never 200 or
 * 404: (a) E05's review answers an unknown reason group; (b) property answers an unknown availability; (c) E05's terms in
 * effect carry an unknown deposit basis, fee basis or charge unit; (d) a port throws; (e) the catalog does not know the
 * shown listing's ward, or places it in another province (listing-detail E07-S1 spec E07S1-D2). With the class's switch
 * back off the same listing answers 200. E05's and property's answers are the real ones, replaced only while the switch
 * says so, through primary ports that delegate every other call ({@code ListingPutLiveUnknownCodeApiPostgresTest}); a
 * context of its own, the rate limiter off. Needs Docker.
 */
@Import(ListingPublicReadUnknownCodeApiPostgresTest.ScratchAnswers.class)
class ListingPublicReadUnknownCodeApiPostgresTest extends ListingPublicReadApiTestBase {

	/** Which answer the primary ports replace now. */
	enum Scratch {
		NONE, GROUP, AVAILABILITY, DEPOSIT_BASIS, FEE_BASIS, CHARGE_UNIT, THROW, WARD_UNKNOWN, WARD_OTHER_PROVINCE
	}

	static volatile Scratch scratch = Scratch.NONE;

	@Override
	String phonePrefix() {
		return "0987";
	}

	@AfterEach
	void switchOff() {
		scratch = Scratch.NONE;
	}

	/** PB-26 (a): E05's review answers a reason group listing does not know: 500, the envelope only. */
	@Test
	void publicRead_unknownReasonGroup_internalError() throws Exception {
		assertFailsClosed(List.of(Scratch.GROUP));
	}

	/** PB-26 (b): property answers an availability listing does not know: 500, the envelope only. */
	@Test
	void publicRead_unknownAvailability_internalError() throws Exception {
		assertFailsClosed(List.of(Scratch.AVAILABILITY));
	}

	/** PB-26 (c): E05's terms in effect carry an unknown deposit basis, fee basis, charge unit: 500 each. */
	@Test
	void publicRead_unknownTermsCodes_internalErrorEach() throws Exception {
		assertFailsClosed(List.of(Scratch.DEPOSIT_BASIS, Scratch.FEE_BASIS, Scratch.CHARGE_UNIT));
	}

	/** PB-26 (d): the read of the units throws: 500, the envelope only. */
	@Test
	void publicRead_portThrows_internalError() throws Exception {
		assertFailsClosed(List.of(Scratch.THROW));
	}

	/**
	 * listing-detail E07-S1 spec E07S1-D2 (e): the catalog does not know the shown listing's ward, or places it in another
	 * province: 500 each, the envelope only.
	 */
	@Test
	void publicRead_wardUnknownOrOtherProvince_internalError() throws Exception {
		assertFailsClosed(List.of(Scratch.WARD_UNKNOWN, Scratch.WARD_OTHER_PROVINCE));
	}

	/**
	 * The visible listing answers 200; with each cause on it answers 500 with no-store and exactly the envelope, its
	 * message naming neither the cause's code nor the listing's; with the switch back off, 200 again.
	 */
	private void assertFailsClosed(List<Scratch> causes) throws Exception {
		String code = publicCodeOf(liveListing().listingId());
		assertEquals(200, publicRead(code).status());

		List<String> answers = new ArrayList<>();
		for (Scratch cause : causes) {
			scratch = cause;
			Result answer = publicRead(code);
			scratch = Scratch.NONE;
			List<String> shown = new ArrayList<>();
			answer.body().properties().forEach(property -> shown.add(property.getKey()));
			String message = answer.body().path("message").asString();
			answers.add(cause + " " + answer.status() + " " + answer.body().path("code").asString() + " "
					+ answer.header("Cache-Control") + " " + shown.stream().sorted().toList() + " errors "
					+ answer.body().path("errors").size() + (message.contains("SCRATCH") || message.contains(code)
					|| answer.rawBody().contains("SCRATCH") ? " names the cause" : ""));
		}
		Result off = publicRead(code);

		List<String> expected = new ArrayList<>();
		for (Scratch cause : causes) {
			expected.add(cause + " 500 INTERNAL_ERROR no-store [code, correlationId, errors, message] errors 0");
		}
		assertEquals(expected, answers);
		assertEquals(200, off.status(), off.rawBody());
	}

	/** E05's review terms with one code replaced as the switch says; the other values as E05 sent them. */
	private static AgreementTermsFacts.Terms scratchTerms(AgreementTermsFacts.Terms terms) {
		if (terms == null || (scratch != Scratch.DEPOSIT_BASIS && scratch != Scratch.FEE_BASIS
				&& scratch != Scratch.CHARGE_UNIT)) {
			return terms;
		}
		List<AgreementTermsFacts.Fee> fees = new ArrayList<>(terms.fees());
		AgreementTermsFacts.Fee first = fees.getFirst();
		if (scratch == Scratch.FEE_BASIS) {
			fees.set(0, new AgreementTermsFacts.Fee(first.name(), "SCRATCH", first.amountOrNull(),
					first.chargeUnitOrNull()));
		} else if (scratch == Scratch.CHARGE_UNIT) {
			fees.set(0, new AgreementTermsFacts.Fee(first.name(), first.basis(), first.amountOrNull(), "SCRATCH"));
		}
		return new AgreementTermsFacts.Terms(terms.monthlyRentOrNull(),
				scratch == Scratch.DEPOSIT_BASIS ? "SCRATCH" : terms.depositBasisOrNull(), terms.depositMonthsOrNull(),
				terms.depositAmountOrNull(), terms.minimumTermMonthsOrNull(), terms.paymentPeriodMonthsOrNull(), fees);
	}

	/** E05's review answer with the group or the terms code the switch asks for, every other field copied. */
	private static AdvertisingReviewFacts scratchReview(AdvertisingReviewFacts facts) {
		boolean group = scratch == Scratch.GROUP;
		return new AdvertisingReviewFacts(facts.unitId(), facts.agreementId(), facts.ended(), !group && facts.allowed(),
				group ? List.of("SCRATCH_GROUP") : facts.reasonGroups(), facts.endDateOrNull(), facts.interiorPhotos(),
				facts.exteriorPhotos(), scratchTerms(facts.inEffectOrNull()), facts.pendingStartDateOrNull(),
				facts.pendingOrNull());
	}

	/** property's availability "SCRATCH", the other fields copied. */
	private static UnitAvailabilityFacts scratchAvailability(UnitAvailabilityFacts unit) {
		return new UnitAvailabilityFacts(unit.unitId(), unit.unitCodeOrNull(), "SCRATCH", unit.availabilityDiffers());
	}

	/**
	 * E05's review answer with the group "SCRATCH_GROUP" or a terms code "SCRATCH", property's availability "SCRATCH",
	 * or a throwing read, each only while the switch says so and in the display facts the detail reads; every other call the
	 * real adapter's.
	 */
	@TestConfiguration
	static class ScratchAnswers {

		@Bean
		@Primary
		AdvertisingRightPort scratchReviewRights(BrokerageAdvertisingRightAdapter real) {
			return new AdvertisingRightPort() {

				@Override
				public List<AgreementStandingFacts> standings(Collection<String> agreementIds, Instant now) {
					return real.standings(agreementIds, now);
				}

				@Override
				public Optional<AdvertisingAnswerFacts> answer(String unitId, String agreementId, Instant now) {
					return real.answer(unitId, agreementId, now);
				}

				@Override
				public Optional<AdvertisingAnswerFacts> answerUnderShareLock(String unitId, String agreementId, Instant now) {
					return real.answerUnderShareLock(unitId, agreementId, now);
				}

				@Override
				public Optional<AgreementTermsFacts> terms(String unitId, String agreementId, Instant now) {
					return real.terms(unitId, agreementId, now);
				}

				@Override
				public Optional<AdvertisingReviewFacts> review(String unitId, String agreementId, Instant now) {
					return real.review(unitId, agreementId, now);
				}

				/** The one read of the detail (SV-362). */
				@Override
				public UnitDisplayFacts displayFacts(Collection<UnitAgreementPair> pairs, Instant now) {
					if (scratch == Scratch.THROW) {
						throw new IllegalStateException("the read of the units failed");
					}
					UnitDisplayFacts facts = real.displayFacts(pairs, now);
					return new UnitDisplayFacts(facts.reviews().stream()
							.map(ListingPublicReadUnknownCodeApiPostgresTest::scratchReview).toList(),
							scratch != Scratch.AVAILABILITY ? facts.units() : facts.units().stream()
									.map(ListingPublicReadUnknownCodeApiPostgresTest::scratchAvailability).toList());
				}
			};
		}

		/** The catalog's ward unknown, or placed in province "00", only while the switch says so; else the real one. */
		@Bean
		@Primary
		WardCatalogPort scratchWardCatalog(PropertyWardCatalogAdapter real) {
			return wardCode -> {
				if (scratch == Scratch.WARD_UNKNOWN) {
					return Optional.empty();
				}
				Optional<WardFacts> ward = real.ward(wardCode);
				return scratch != Scratch.WARD_OTHER_PROVINCE ? ward : ward.map(facts -> new WardFacts(facts.wardCode(),
						facts.wardName(), facts.wardType(), "00", facts.provinceName()));
			};
		}
	}
}
