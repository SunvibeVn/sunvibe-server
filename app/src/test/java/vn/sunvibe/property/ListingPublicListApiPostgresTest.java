package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * The anonymous public list over HTTP on PostgreSQL (listing-search E07-S13 spec section 3, E07S13-D5 to D8, D11;
 * criteria AC-1, AC-6, AC-8, AC-12): shown listings newest confirmation first, each card exactly the thirteen keys of
 * {@code ListingPublicCard}, {@code no-store}; a token of any kind changes nothing; a page that is not an integer from 1
 * to 50 answers the one 400 entry naming {@code page} and never the value; a repeated page binds its first value and an
 * empty one the default (A-2); other query parameters are ignored; a hidden listing is in no card; HEAD answers 405 to a
 * signed-in caller and 401 to an anonymous one on both public paths. The shared database may hold other shown listings
 * (A-1): the assertions filter the cards by this test's own codes. Needs Docker.
 */
class ListingPublicListApiPostgresTest extends ListingPublicReadApiTestBase {

	private static final String LIST = "/api/v1/public/listings";
	private static final List<String> CARD_KEYS = List.of("areaSqm", "bathrooms", "bedrooms", "code", "lastConfirmedOn",
			"mandatoryFees", "monthlyRent", "propertyType", "provinceName", "title", "urlWords", "wardName", "wardType");
	private static final String RENT = "{\"amount\":8000000,\"currency\":\"VND\",\"unit\":\"MONTH\"}";

	@Override
	String phonePrefix() {
		return "0991";
	}

	/**
	 * AC-1, E07S13-D6, D8: three shown listings confirmed 1, 3 and 2 days ago come in the order 1, 2, 3; each card holds
	 * exactly the card's keys with the live revision's values and the confirmation date; the answer has its count fields
	 * and {@code Cache-Control: no-store}.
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
						"title " + TITLE),
				List.of(String.valueOf(answer.header("Cache-Control")), "answer " + names(answer.body()),
						"codes " + own.stream().map(card -> card.path("code").asString()).toList(),
						"keys " + names(own.get(0)) + " " + names(own.get(1)) + " " + names(own.get(2)),
						"urlWords " + first.path("urlWords").asString(), first.path("provinceName").asString() + " "
								+ first.path("wardName").asString() + " " + first.path("wardType").asString(),
						"lastConfirmedOn " + first.path("lastConfirmedOn").asString(),
						"rent " + first.path("monthlyRent"), "fees " + fees, "title " + first.path("title").asString()));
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
