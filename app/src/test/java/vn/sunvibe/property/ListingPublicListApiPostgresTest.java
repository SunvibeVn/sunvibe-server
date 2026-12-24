package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpRequest;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * The anonymous public list over HTTP on PostgreSQL (listing-search E07-S13 spec section 3, E07S13-D5 to D8, D11;
 * criteria AC-1, AC-6, AC-8, AC-12): shown listings newest confirmation first, each card exactly the sixteen keys of
 * {@code ListingPublicCard}, {@code no-store}; a token of any kind changes nothing; a page that is not an integer from 1
 * to 50 answers the one 400 entry naming {@code page} and never the value; a repeated page binds its first value and an
 * empty one the default (A-2); other query parameters are ignored; a hidden listing is in no card; HEAD answers 405 to a
 * signed-in caller and 401 to an anonymous one on both public paths. The shared database may hold other shown listings
 * (A-1): the assertions filter the cards by this test's own codes. Needs Docker.
 */
class ListingPublicListApiPostgresTest extends ListingPublicReadApiTestBase {

	private static final String LIST = "/api/v1/public/listings";
	private static final List<String> CARD_KEYS = List.of("areaSqm", "bathrooms", "bedrooms", "code", "flexibleHours",
			"lastConfirmedOn", "mandatoryFees", "monthlyRent", "noSharedLandlord", "petsAllowed", "propertyType",
			"provinceName", "title", "urlWords", "wardName", "wardType");
	private static final String RENT = "{\"amount\":8000000,\"currency\":\"VND\",\"unit\":\"MONTH\"}";

	@Override
	String phonePrefix() {
		return "0991";
	}

	/**
	 * AC-1, E07S13-D6, D8: three shown listings confirmed 1, 3 and 2 days ago come in the order 1, 2, 3; each card holds
	 * exactly the card's keys with the live revision's values and the confirmation date; the answer has its count fields
	 * and {@code Cache-Control: no-store}. E07-S9 spec 4.2 (S9-AC-7; E07S9-D5): the live revision has no landlord living
	 * there and free hours, and its pets value is {@code NOT_ALLOWED}.
	 */
	@Test
	void listGet_visibleListings_orderAndCardFields() throws Exception {
		String oneDay = liveListing().listingId();
		String threeDays = liveListing().listingId();
		String twoDays = liveListing().listingId();
		confirmedDaysAgo(oneDay, 1);
		confirmedDaysAgo(threeDays, 3);
		confirmedDaysAgo(twoDays, 2);
		List<String> codes = List.of(publicCodeOf(oneDay), publicCodeOf(twoDays), publicCodeOf(threeDays));

		Result answer = list("");

		assertEquals(200, answer.status(), answer.rawBody());
		List<JsonNode> own = ownCards(answer, Set.copyOf(codes));
		assertEquals(3, own.size(), answer.rawBody());
		JsonNode first = own.getFirst();
		List<String> fees = new ArrayList<>();
		first.path("mandatoryFees").forEach(fee -> fees.add(fee.path("name").asString()));
		// one comparison, so a red names every part that differs
		assertEquals(List.of("no-store", "answer [cards, count, countCapped, hasNext]", "codes " + codes,
						"keys " + CARD_KEYS + " " + CARD_KEYS + " " + CARD_KEYS,
						"urlWords nha-nguyen-can-1-phong-ngu-phuong-hai-chau", "Đà Nẵng Hải Châu WARD",
						"lastConfirmedOn " + today().minusDays(1), "rent " + RENT, "fees [Electricity, Water]",
						"title " + TITLE, "conditions true true false"),
				List.of(String.valueOf(answer.header("Cache-Control")), "answer " + names(answer.body()),
						"codes " + own.stream().map(card -> card.path("code").asString()).toList(),
						"keys " + names(own.get(0)) + " " + names(own.get(1)) + " " + names(own.get(2)),
						"urlWords " + first.path("urlWords").asString(), first.path("provinceName").asString() + " "
								+ first.path("wardName").asString() + " " + first.path("wardType").asString(),
						"lastConfirmedOn " + first.path("lastConfirmedOn").asString(),
						"rent " + first.path("monthlyRent"), "fees " + fees, "title " + first.path("title").asString(),
						"conditions " + first.path("noSharedLandlord") + " " + first.path("flexibleHours") + " "
								+ first.path("petsAllowed")));
		assertTrue(answer.body().path("count").asInt() >= 3, answer.rawBody());
		assertTrue(answer.body().path("countCapped").isBoolean(), answer.rawBody());
	}

	/** AC-6: anonymous, with a valid token and with a token that is not one: the same answer. */
	@Test
	void listGet_anonymousValidOrInvalidBearer_sameAnswer() throws Exception {
		String code = publicCodeOf(liveListing().listingId());

		Result anonymous = list("");
		Result signedIn = api.get(sale, LIST);
		Result badToken = api.send(api.request(null, LIST).header("Authorization", "Bearer not-a-token-0000")
				.GET().build());

		assertEquals(200, anonymous.status(), anonymous.rawBody());
		assertEquals(1, ownCards(anonymous, Set.of(code)).size(), anonymous.rawBody());
		assertEquals(List.of("200 " + anonymous.body(), "200 " + anonymous.body()),
				List.of(signedIn.status() + " " + signedIn.body(), badToken.status() + " " + badToken.body()));
	}

	/**
	 * E07S13-D5: a page that is not an integer or lies outside 1 to 50 answers 400 VALIDATION_FAILED with the one entry
	 * naming {@code page}, never the value sent, with {@code no-store}.
	 */
	@Test
	void listGet_badPage_validationFailedWithoutValue() throws Exception {
		List<String> expected = new ArrayList<>();
		List<String> answers = new ArrayList<>();
		for (String page : List.of("abc", "0", "51", "1.5", "-1", "99999999999")) {
			Result answer = list("?page=" + page);
			// the body as sent (rawBody() starts with the status), its correlation id taken out
			String withoutCorrelation = answer.response().body()
					.replace(answer.body().path("correlationId").asString(), "");
			expected.add(page + " 400 VALIDATION_FAILED Validation failed. [{\"field\":\"page\",\"message\":\"This value"
					+ " is not accepted.\"}] no-store");
			answers.add(page + " " + answer.status() + " " + answer.body().path("code").asString() + " "
					+ answer.body().path("message").asString() + " " + answer.body().path("errors") + " "
					+ answer.header("Cache-Control") + (withoutCorrelation.contains(page) ? " echoes the value" : ""));
		}

		assertEquals(expected, answers);
	}

	/** A-2: a repeated page binds its first value, an empty one the default; a first value that is no integer is 400. */
	@Test
	void listGet_repeatedOrEmptyPage_firstValueOrDefault() throws Exception {
		publicCodeOf(liveListing().listingId());
		Result pageOne = list("?page=1");

		Result repeated = list("?page=1&page=99");
		Result empty = list("?page=");
		Result badFirst = list("?page=abc&page=1");

		assertEquals(200, pageOne.status(), pageOne.rawBody());
		assertEquals(List.of("200 " + pageOne.body(), "200 " + pageOne.body(), "400 VALIDATION_FAILED"),
				List.of(repeated.status() + " " + repeated.body(), empty.status() + " " + empty.body(),
						badFirst.status() + " " + badFirst.body().path("code").asString()));
	}

	/** E07S13-D5: only {@code page} is read; another query parameter changes nothing. */
	@Test
	void listGet_otherQueryParameters_ignored() throws Exception {
		publicCodeOf(liveListing().listingId());

		Result plain = list("?page=1");
		Result withType = list("?type=APARTMENT&page=1");

		assertEquals(200, plain.status(), plain.rawBody());
		assertEquals(plain.status() + " " + plain.body(), withType.status() + " " + withType.body());
	}

	/** AC-1, E07S13-D7: a listing stored Paused is in no card, while a shown one is. */
	@Test
	void listGet_hiddenListing_absent() throws Exception {
		String shown = publicCodeOf(liveListing().listingId());
		String pausedId = liveListing().listingId();
		String paused = publicCodeOf(pausedId);
		assertEquals(1, jdbc.update("update listings set state = 'PAUSED' where id = ?", pausedId));

		Result answer = list("");

		assertEquals(200, answer.status(), answer.rawBody());
		assertEquals(List.of(shown), ownCards(answer, Set.of(shown, paused)).stream()
				.map(card -> card.path("code").asString()).toList());
	}

	/** E07S13-D11: a signed-in HEAD of either public path answers 405 with Allow GET, no-store and no body. */
	@Test
	void head_eitherPublicPathSignedIn_methodNotAllowed() throws Exception {
		String code = publicCodeOf(liveListing().listingId());

		List<String> answers = new ArrayList<>();
		for (String path : List.of(LIST, PUBLIC + code)) {
			Result answer = head(sale, path);
			answers.add(path + " " + answer.status() + " " + answer.header("Allow") + " " + answer.header("Cache-Control")
					+ " body " + answer.response().body().length());
		}

		assertEquals(List.of(LIST + " 405 GET no-store body 0", PUBLIC + code + " 405 GET no-store body 0"), answers);
	}

	/** E07S13-D11: an anonymous HEAD of either public path is not a public GET: 401 on both. */
	@Test
	void head_eitherPublicPathAnonymous_unauthorized() throws Exception {
		String code = publicCodeOf(liveListing().listingId());

		assertEquals(List.of(401, 401), List.of(head(null, LIST).status(), head(null, PUBLIC + code).status()));
	}

	// ==================== listing-search E07-S8: place filters and the three orders (spec 4.1) ====================

	/**
	 * listing-search E07-S8 spec 4.1 (S8-AC-6; E07S8-D7, D9; listing-search BR-3, BR-4): four listings at four rents, A
	 * and C in Hải Vân (20194), B in Liên Chiểu (20197), D left in Hải Châu (20242). Filtered by Đà Nẵng and the first
	 * two wards: the rent ascending gives A, C, B; the rent descending B, C, A; the default, the latest put live first (all
	 * four confirmed today), C, B, A. D is in no answer; each card's rent is the rent its agreement holds.
	 */
	@Test
	void publicList_filtersAndSort_200InOrder() throws Exception {
		String a = liveListingAtRent(6_000_000L);
		placedAt(a, "20194");
		String b = liveListingAtRent(7_000_000L);
		placedAt(b, "20197");
		String c = liveListingAtRent(6_500_000L);
		placedAt(c, "20194");
		String d = liveListingAtRent(5_000_000L);
		List<String> codes = List.of(publicCodeOf(a), publicCodeOf(b), publicCodeOf(c), publicCodeOf(d));
		String places = "?province=48&ward=20194&ward=20197";

		List<String> answers = new ArrayList<>();
		for (String sort : List.of("&sort=RENT_ASC", "&sort=RENT_DESC", "")) {
			Result answer = list(places + sort);
			List<JsonNode> own = ownCards(answer, Set.copyOf(codes));
			answers.add(sort + " " + answer.status() + " " + answer.header("Cache-Control") + " "
					+ own.stream().map(card -> card.path("code").asString()).toList() + " rents "
					+ own.stream().map(card -> card.path("monthlyRent").path("amount").asLong()).toList());
		}

		assertEquals(List.of(
						"&sort=RENT_ASC 200 no-store " + List.of(codes.get(0), codes.get(2), codes.get(1)) + " rents "
								+ List.of(6_000_000L, 6_500_000L, 7_000_000L),
						"&sort=RENT_DESC 200 no-store " + List.of(codes.get(1), codes.get(2), codes.get(0)) + " rents "
								+ List.of(7_000_000L, 6_500_000L, 6_000_000L),
						" 200 no-store " + List.of(codes.get(2), codes.get(1), codes.get(0)) + " rents "
								+ List.of(6_500_000L, 7_000_000L, 6_000_000L)),
				answers);
	}

	/** S8-AC-6 (E07S8-D7): a province or ward code no publication holds answers 200 with count 0 and no card. */
	@Test
	void publicList_unknownCodes_200Empty() throws Exception {
		publicCodeOf(liveListing().listingId());

		List<String> answers = new ArrayList<>();
		for (String query : List.of("?province=99", "?ward=99999", "?province=ZZ1")) {
			Result answer = list(query);
			answers.add(query + " " + answer.status() + " count " + answer.body().path("count").asInt() + " cards "
					+ answer.body().path("cards").size());
		}

		assertEquals(List.of("?province=99 200 count 0 cards 0", "?ward=99999 200 count 0 cards 0",
				"?province=ZZ1 200 count 0 cards 0"), answers);
	}

	/**
	 * S8-AC-6 (E07S8-D7, P7; ADR-012 decision 4): a province or ward outside the pattern (an empty value included), a
	 * repeated province, wards joined by a comma, eleven wards, a sort outside the enum or in other letters: 400
	 * VALIDATION_FAILED with the one entry naming only its parameter, never a value sent, with {@code no-store}. E07-S9
	 * spec 4.1 (S9-AC-5; E07S9-D1): the same for a rent bound that is no integer, is negative or is above 15 digits.
	 */
	@Test
	void publicList_badValues_400NamesParameterOnly() throws Exception {
		List<String> elevenWards = new ArrayList<>();
		for (int index = 1; index <= 11; index++) {
			elevenWards.add("ward=%05d".formatted(30_000 + index));
		}
		Map<String, String> parameterOf = new LinkedHashMap<>();
		parameterOf.put("province=4-8", "province");
		parameterOf.put("province=", "province");
		parameterOf.put("province=12345678901", "province");
		parameterOf.put("province=48&province=01", "province");
		parameterOf.put("ward=", "ward");
		parameterOf.put("ward=20194,20242", "ward");
		parameterOf.put("ward=20194&ward=", "ward");
		parameterOf.put(String.join("&", elevenWards), "ward");
		parameterOf.put("sort=PRICE", "sort");
		parameterOf.put("sort=rent_asc", "sort");
		for (String name : List.of("rentFrom", "rentTo")) {
			for (String value : List.of("abc", "1.5", "-1", "1000000000000000")) {
				parameterOf.put(name + "=" + value, name);
			}
		}

		List<String> expected = new ArrayList<>();
		List<String> answers = new ArrayList<>();
		for (Map.Entry<String, String> bad : parameterOf.entrySet()) {
			Result answer = list("?" + bad.getKey());
			// the body as sent (rawBody() starts with the status), its correlation id taken out
			String withoutCorrelation = answer.response().body()
					.replace(answer.body().path("correlationId").asString(), "");
			List<String> echoed = valuesOf(bad.getKey()).stream().filter(withoutCorrelation::contains).toList();
			expected.add(bad.getKey() + " 400 VALIDATION_FAILED Validation failed. [{\"field\":\"" + bad.getValue()
					+ "\",\"message\":\"This value is not accepted.\"}] no-store echoes []");
			answers.add(bad.getKey() + " " + answer.status() + " " + answer.body().path("code").asString() + " "
					+ answer.body().path("message").asString() + " " + answer.body().path("errors") + " "
					+ answer.header("Cache-Control") + " echoes " + echoed);
		}

		assertEquals(expected, answers);
	}

	// ==================== listing-search E07-S9: the rent range (spec 4.1) ====================

	/**
	 * listing-search E07-S9 spec 4.1 (S9-AC-1; E07S9-D1; listing-search BR-3): six listings on the edges of the four ranges
	 * of the price box; each range holds exactly its own, both ends included, in the order asked for.
	 */
	@Test
	void publicList_rentRange_200InOrder() throws Exception {
		Set<String> codes = new HashSet<>();
		for (long rent : List.of(7_999_999L, 12_000_000L, 4_999_999L, 8_000_000L, 5_000_000L, 11_999_999L)) {
			codes.add(publicCodeOf(liveListingAtRent(rent)));
		}

		List<String> answers = new ArrayList<>();
		for (String range : List.of("rentTo=4999999", "rentFrom=5000000&rentTo=7999999",
				"rentFrom=8000000&rentTo=11999999", "rentFrom=12000000")) {
			for (String sort : List.of("RENT_ASC", "RENT_DESC")) {
				Result answer = list("?" + range + "&sort=" + sort);
				answers.add(range + " " + sort + " " + answer.status() + " " + answer.header("Cache-Control") + " "
						+ rentsOf(ownCards(answer, codes)));
			}
		}

		assertEquals(List.of("rentTo=4999999 RENT_ASC 200 no-store [4999999]",
						"rentTo=4999999 RENT_DESC 200 no-store [4999999]",
						"rentFrom=5000000&rentTo=7999999 RENT_ASC 200 no-store [5000000, 7999999]",
						"rentFrom=5000000&rentTo=7999999 RENT_DESC 200 no-store [7999999, 5000000]",
						"rentFrom=8000000&rentTo=11999999 RENT_ASC 200 no-store [8000000, 11999999]",
						"rentFrom=8000000&rentTo=11999999 RENT_DESC 200 no-store [11999999, 8000000]",
						"rentFrom=12000000 RENT_ASC 200 no-store [12000000]",
						"rentFrom=12000000 RENT_DESC 200 no-store [12000000]"),
				answers);
	}

	/** S9-AC-4 (E07S9-D1): a lower rent above the upper one is no error: 200 with count 0 and no card. */
	@Test
	void publicList_rentFromAboveTo_200Empty() throws Exception {
		publicCodeOf(liveListing().listingId());

		Result answer = list("?rentFrom=8000001&rentTo=7999999");

		assertEquals("200 count 0 cards 0 no-store", answer.status() + " count " + answer.body().path("count").asInt(-1)
				+ " cards " + answer.body().path("cards").size() + " " + answer.header("Cache-Control"));
	}

	/** S9-AC-4 (E07S9-D1): an empty rent reads as not given; of a repeated one the first value counts. */
	@Test
	void publicList_repeatedOrEmptyRent_firstValueOrNone() throws Exception {
		Set<String> codes = Set.of(publicCodeOf(liveListingAtRent(5_000_000L)),
				publicCodeOf(liveListingAtRent(9_000_000L)));

		List<String> answers = new ArrayList<>();
		for (String query : List.of("rentFrom=&rentTo=", "rentFrom=8000000&rentFrom=1",
				"rentTo=8000000&rentTo=99000000")) {
			Result answer = list("?" + query + "&sort=RENT_ASC");
			answers.add(query + " " + answer.status() + " " + rentsOf(ownCards(answer, codes)));
		}

		assertEquals(List.of("rentFrom=&rentTo= 200 [5000000, 9000000]", "rentFrom=8000000&rentFrom=1 200 [9000000]",
				"rentTo=8000000&rentTo=99000000 200 [5000000]"), answers);
	}

	/** The monthly rents of these cards, in their order. */
	private static List<Long> rentsOf(List<JsonNode> cards) {
		return cards.stream().map(card -> card.path("monthlyRent").path("amount").asLong()).toList();
	}

	/** The values of a query, each comma part on its own, empty ones left out. */
	private static List<String> valuesOf(String query) {
		List<String> values = new ArrayList<>();
		for (String pair : query.split("&")) {
			for (String value : pair.substring(pair.indexOf('=') + 1).split(",")) {
				if (!value.isEmpty()) {
					values.add(value);
				}
			}
		}
		return values;
	}

	/**
	 * E07S8-P17: a listing shown now whose agreement holds that monthly rent: the chain of {@code activated} with the draft
	 * saved again at that rent before it is sent, then the steps of {@code ListingPublicListStatementsPostgresTest.visible}.
	 * E05's terms in effect, the revision's terms and the publication then hold the same rent; the fee policy is a
	 * percentage of the rent, so it takes any rent. Answers the listing id.
	 */
	private String liveListingAtRent(long monthlyRent) throws Exception {
		LocalDate start = today();
		LocalDate end = today().plusMonths(6);
		Chain chain = drafted(start, end);
		String agreementId = chain.agreementId();
		Map<String, Object> body = AgreementFeePolicyApiPostgresTest.complete(rowVersion(agreementId));
		body.put("startDate", start.toString());
		body.put("endDate", end.toString());
		// AgreementDraftApiPostgresTest.example puts the terms as a Map<String, Object>
		@SuppressWarnings("unchecked")
		Map<String, Object> terms = (Map<String, Object>) body.get("terms");
		terms.put("monthlyRent", AgreementDraftApiPostgresTest.rent(monthlyRent));
		Result saved = api.put(sale, AGREEMENTS + "/" + agreementId + "/draft", body);
		assertEquals(204, saved.status(), saved.rawBody());
		send(agreementId);
		confirm(chain.owner(), agreementId, 1);
		Result activated = activate(admin, agreementId);
		assertEquals(204, activated.status(), activated.rawBody());
		Drafting drafting = new Drafting(chain, newListing(sale, agreementId));
		String listingId = drafting.listingId();
		submitted(drafting);
		unitAvailability(chain.unitId(), "OCCUPIED");
		Result recorded = recordFreshness(sale, listingId, validRecord(dataVersion(listingId)));
		assertEquals(201, recorded.status(), recorded.rawBody());
		decided(reviewer, listingId, "1", approval(dataVersion(listingId)));
		assertEquals("APPROVED", revisionStatus(listingId, 1));
		unitAvailability(chain.unitId(), "AVAILABLE");
		putLiveOk(listingId);
		return listingId;
	}

	/** E07S8-P17: the listing's publication placed in that seed ward of Đà Nẵng (48); a place is no display condition. */
	private void placedAt(String listingId, String wardCode) {
		assertEquals(1, jdbc.update("update listing_publications set province_code = '48', ward_code = ?"
				+ " where listing_id = ?", wardCode, listingId));
	}

	private Result list(String query) throws Exception {
		return api.get(null, LIST + query);
	}

	private Result head(TestUser callerOrNull, String path) throws Exception {
		return api.send(api.request(callerOrNull, path).method("HEAD", HttpRequest.BodyPublishers.noBody()).build());
	}

	/** The answer's cards whose code is one of these, in the answer's order. */
	private static List<JsonNode> ownCards(Result answer, Set<String> codes) {
		List<JsonNode> own = new ArrayList<>();
		answer.body().path("cards").forEach(card -> {
			if (codes.contains(card.path("code").asString())) {
				own.add(card);
			}
		});
		return own;
	}

	private static List<String> names(JsonNode node) {
		List<String> names = new ArrayList<>();
		node.properties().forEach(entry -> names.add(entry.getKey()));
		return names.stream().sorted().toList();
	}
}
