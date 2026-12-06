package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import vn.sunvibe.integration.PropertyUnitInventoryAdapter;
import vn.sunvibe.integration.PropertyWardCatalogAdapter;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingAnswerFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementTermsFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitAgreementPair;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAddressFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitInventoryPort;
import vn.sunvibe.listing.core.application.shared.external.property.WardCatalogPort;
import vn.sunvibe.listing.core.application.shared.external.property.WardFacts;

/**
 * The public list fails closed (listing-search E07-S13 spec E07S13-D9; criterion AC-10; E07S1-D2): for a shown listing,
 * each cause in turn answers 500 INTERNAL_ERROR with {@code Cache-Control: no-store} and the error envelope only, naming
 * neither the listing's code nor the cause, never a list without it: (a) E05's set read answers an unknown reason group
 * or property's set read an unknown availability, so an entry cannot be read; (b) the catalog does not know the card's
 * ward, or places it in another province. With the class's switch back off the same listing is among the cards again.
 * E05's and property's answers are the real ones, replaced only while the switch says so, through primary ports that
 * delegate every other call, as {@code ListingPublicReadUnknownCodeApiPostgresTest} does; the list reads E05 through
 * the set form {@code reviews(...)}, so its double overrides it too. A context of its own, the rate limiter off. Needs
 * Docker.
 */
@Import(ListingPublicListUnknownCodeApiPostgresTest.ScratchAnswers.class)
class ListingPublicListUnknownCodeApiPostgresTest extends ListingPublicReadApiTestBase {

	private static final String LIST = "/api/v1/public/listings";

	/** Which answer the primary ports replace now. */
	enum Scratch {
		NONE, GROUP, AVAILABILITY, WARD_UNKNOWN, WARD_OTHER_PROVINCE
	}

	static volatile Scratch scratch = Scratch.NONE;

	@Override
	String phonePrefix() {
		return "0992";
	}

	@AfterEach
	void switchOff() {
		scratch = Scratch.NONE;
	}

	/** E07S13-D9: an entry the set read leaves unreadable (an unknown group, an unknown availability) fails the list. */
	@Test
	void listGet_unreadableEntry_internalErrorNoData() throws Exception {
		assertFailsClosed(List.of(Scratch.GROUP, Scratch.AVAILABILITY));
	}

	/** E07S13-D9, E07S1-D2: a card's ward the catalog does not know, or places in another province, fails the list. */
	@Test
	void listGet_wardUnknownOrOtherProvince_internalErrorNoData() throws Exception {
		assertFailsClosed(List.of(Scratch.WARD_UNKNOWN, Scratch.WARD_OTHER_PROVINCE));
	}

	/**
	 * The shown listing is among the cards; with each cause on, 500 with no-store and exactly the envelope, its message
	 * and raw body naming neither the listing's code nor the cause; with the switch back off, among the cards again.
	 */
	private void assertFailsClosed(List<Scratch> causes) throws Exception {
		String code = publicCodeOf(liveListing().listingId());
		Result before = list();
		assertEquals(200, before.status(), before.rawBody());
		assertTrue(codes(before).contains(code), before.rawBody());

		List<String> answers = new ArrayList<>();
		for (Scratch cause : causes) {
			scratch = cause;
			Result answer = list();
			scratch = Scratch.NONE;
			List<String> shown = new ArrayList<>();
			answer.body().properties().forEach(property -> shown.add(property.getKey()));
			String message = answer.body().path("message").asString();
			answers.add(cause + " " + answer.status() + " " + answer.body().path("code").asString() + " "
					+ answer.header("Cache-Control") + " " + shown.stream().sorted().toList() + " errors "
					+ answer.body().path("errors").size() + (message.contains("SCRATCH") || message.contains(code)
					|| answer.rawBody().contains("SCRATCH") || answer.rawBody().contains(code) ? " names the cause" : ""));
		}
		Result off = list();

		List<String> expected = new ArrayList<>();
		for (Scratch cause : causes) {
			expected.add(cause + " 500 INTERNAL_ERROR no-store [code, correlationId, errors, message] errors 0");
		}
		assertEquals(expected, answers);
		assertEquals(200, off.status(), off.rawBody());
		assertTrue(codes(off).contains(code), off.rawBody());
	}

	private Result list() throws Exception {
		return api.get(null, LIST);
	}

	private static List<String> codes(Result answer) {
		List<String> codes = new ArrayList<>();
		answer.body().path("cards").forEach(card -> codes.add(card.path("code").asString()));
		return codes;
	}

	/** E05's review answer with the group "SCRATCH_GROUP", every other field copied. */
	private static AdvertisingReviewFacts scratchGroup(AdvertisingReviewFacts facts) {
		return new AdvertisingReviewFacts(facts.unitId(), facts.agreementId(), facts.ended(), false,
				List.of("SCRATCH_GROUP"), facts.endDateOrNull(), facts.interiorPhotos(), facts.exteriorPhotos(),
				facts.inEffectOrNull(), facts.pendingStartDateOrNull(), facts.pendingOrNull());
	}

	/**
	 * E05's review answers with the group "SCRATCH_GROUP" (one pair and the set form), property's availability
	 * "SCRATCH", the catalog's ward unknown or in province "00", each only while the switch says so; every other call the
	 * real adapter's.
	 */
	@TestConfiguration
	static class ScratchAnswers {

		@Bean
		@Primary
		AdvertisingRightPort scratchReviewRights(BrokerageAdvertisingRightAdapter real) {
			return new AdvertisingRightPort() {

				@Override
				public List<AgreementStandingFacts> standings(Collection<String> agreementIds) {
					return real.standings(agreementIds);
				}

				@Override
				public Optional<AdvertisingAnswerFacts> answer(String unitId, String agreementId) {
					return real.answer(unitId, agreementId);
				}

				@Override
				public Optional<AdvertisingAnswerFacts> answerUnderShareLock(String unitId, String agreementId) {
					return real.answerUnderShareLock(unitId, agreementId);
				}

				@Override
				public Optional<AgreementTermsFacts> terms(String unitId, String agreementId) {
					return real.terms(unitId, agreementId);
				}

				@Override
				public Optional<AdvertisingReviewFacts> review(String unitId, String agreementId) {
					Optional<AdvertisingReviewFacts> review = real.review(unitId, agreementId);
					return scratch == Scratch.GROUP ? review.map(ListingPublicListUnknownCodeApiPostgresTest::scratchGroup)
							: review;
				}

				/** The set form the list reads (round-1 repair): without it the port's default refuses every list GET. */
				@Override
				public List<AdvertisingReviewFacts> reviews(Collection<UnitAgreementPair> pairs) {
					List<AdvertisingReviewFacts> reviews = real.reviews(pairs);
					return scratch != Scratch.GROUP ? reviews : reviews.stream()
							.map(ListingPublicListUnknownCodeApiPostgresTest::scratchGroup)
							.toList();
				}
			};
		}

		@Bean
		@Primary
		UnitInventoryPort scratchAvailabilityUnits(PropertyUnitInventoryAdapter real) {
			return new UnitInventoryPort() {

				@Override
				public List<UnitAvailabilityFacts> availability(Collection<String> unitIds) {
					List<UnitAvailabilityFacts> facts = real.availability(unitIds);
					return scratch != Scratch.AVAILABILITY ? facts : facts.stream()
							.map(unit -> new UnitAvailabilityFacts(unit.unitId(), unit.unitCodeOrNull(), "SCRATCH",
									unit.availabilityDiffers()))
							.toList();
				}

				@Override
				public Optional<UnitAddressFacts> address(String unitId) {
					return real.address(unitId);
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
