package vn.sunvibe.config.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.handler.MappedInterceptor;
import org.springframework.web.servlet.handler.WebRequestHandlerInterceptorAdapter;

/**
 * Open-in-view stays for every endpoint except the listed ones (survey-media spec A-13; ADR-012 decision 8; SV-173): on
 * those no EntityManager, and so no pooled connection, is bound outside their own transactions; the server-wide switch
 * is a separate decision.
 */
class OpenInViewExceptMediaContentConfigTest {

	private final List<Object> interceptors = registered();

	@Test
	void contentPaths_haveNoEntityManagerBound() {
		MappedInterceptor openInView = openInView();

		assertFalse(openInView.matches(request("PUT", "/api/v1/staff/survey-media/01JMEDIA0000000000000000AA/content")));
		assertFalse(openInView.matches(request("GET",
				"/api/v1/staff/survey-media/01JMEDIA0000000000000000AA/content/thumbnail")));
	}

	@Test
	void otherPaths_keepOpenInView() {
		MappedInterceptor openInView = openInView();

		for (String path : List.of("/api/v1/properties", "/api/v1/me")) {
			assertTrue(openInView.matches(request("GET", path)), path);
		}
	}

	/** The seven group saves of a checklist read their body with no EntityManager bound; so do the paths beside them. */
	@Test
	void checklistPaths_haveNoEntityManagerBound() {
		MappedInterceptor openInView = openInView();
		String checklist = "/api/v1/staff/survey-checklists/01JCHECKLIST00000000000000";

		for (String group : List.of("identification", "parts", "dimensions", "condition", "safety", "amenities", "terms")) {
			assertFalse(openInView.matches(request("PUT", checklist + "/" + group)), group);
		}
		for (String other : List.of("", "/media", "/submission", "/decision", "/revisions", "/takeovers", "/takeovers/1",
				"/requalification")) {
			assertFalse(openInView.matches(request("GET", checklist + other)), other);
		}
	}

	/** SV-173: every other path of survey-service, those under a lead included. */
	@Test
	void surveyPaths_haveNoEntityManagerBound() {
		MappedInterceptor openInView = openInView();

		for (String path : List.of("/api/v1/staff/survey-checklists/review-queue", "/api/v1/staff/survey-appointments",
				"/api/v1/staff/survey-appointments/x/visit", "/api/v1/staff/survey-media/x/removal",
				"/api/v1/staff/survey-media/x/hold-release", "/api/v1/staff/owner-leads/x/survey",
				"/api/v1/staff/owner-leads/x/survey-appointments", "/api/v1/staff/owner-leads/x/survey-overlaps",
				"/api/v1/staff/owner-leads/x/survey-resumptions")) {
			assertFalse(openInView.matches(request("GET", path)), path);
		}
	}

	/** SV-173: every path of acquisition-service, those under a lead included. */
	@Test
	void acquisitionPaths_haveNoEntityManagerBound() {
		MappedInterceptor openInView = openInView();

		for (String path : List.of("/api/v1/public/owner-intake-requests", "/api/v1/staff/owner-leads",
				"/api/v1/staff/owner-leads/x", "/api/v1/staff/owner-leads/assignments",
				"/api/v1/staff/owner-leads/x/assign", "/api/v1/staff/owner-leads/x/status-changes",
				"/api/v1/staff/owner-leads/x/intent-changes", "/api/v1/staff/owner-leads/x/activities",
				"/api/v1/staff/owner-lead-assignees", "/api/v1/staff/sale-territories",
				"/api/v1/staff/sale-territories/20194")) {
			assertFalse(openInView.matches(request("GET", path)), path);
		}
	}

	/** SV-173: every path of property-service but the direct create; one that a pattern covers before it exists too. */
	@Test
	void propertyPaths_haveNoEntityManagerBound() {
		MappedInterceptor openInView = openInView();
		String intake = "/api/v1/staff/owner-leads/x/inventory-intake";

		for (String path : List.of(intake, intake + "/selection", intake + "/owner-confirmation",
				intake + "/owner-check/start", intake + "/suspensions/x/release", intake + "/landlord",
				intake + "/paper-check/refusal", "/api/v1/staff/inventory-cases", "/api/v1/staff/inventory-cases/x",
				"/api/v1/staff/inventory-cases/x/decision", "/api/v1/staff/inventory-cases/x/a-later-command",
				"/api/v1/me/property-confirmations", "/api/v1/me/property-confirmations/x/confirm",
				"/api/v1/public/provinces", "/api/v1/public/provinces/48/wards")) {
			assertFalse(openInView.matches(request("GET", path)), path);
		}
	}

	/** E05-S1 spec S1-D8, ADR-012 decision 8: the brokerage eligibility read runs without open-in-view. */
	@Test
	void eligibilityPath_hasNoEntityManagerBound() {
		MappedInterceptor openInView = openInView();

		assertFalse(openInView.matches(request("GET",
				"/api/v1/staff/owner-leads/01JLEAD000000000000000000A/brokerage-eligibility")));
	}

	/** E05-S2 spec S2-D13, ADR-012 decision 8: the agreement create and detail run without open-in-view. */
	@Test
	void agreementPaths_haveNoEntityManagerBound() {
		MappedInterceptor openInView = openInView();

		assertFalse(openInView.matches(request("POST", "/api/v1/staff/brokerage-agreements")));
		assertFalse(openInView.matches(request("GET", "/api/v1/staff/brokerage-agreements/01JAGREEMENT00000000000000")));
		assertFalse(openInView.matches(request("GET",
				"/api/v1/staff/owner-leads/01JLEAD000000000000000000A/brokerage-eligibility")));
	}

	/** E05-S3 spec S3-D16, ADR-012 decision 8: the draft write and the survey reference run without open-in-view. */
	@Test
	void draftAndSurveyTermsPaths_haveNoEntityManagerBound() {
		MappedInterceptor openInView = openInView();

		assertFalse(openInView.matches(request("PUT", "/api/v1/staff/brokerage-agreements/01JAGREEMENT00000000000000/draft")));
		assertFalse(openInView.matches(request("GET",
				"/api/v1/staff/brokerage-agreements/01JAGREEMENT00000000000000/survey-terms")));
	}

	/** E05-S4 spec S4-D12, ADR-012 decision 8: the draft submission runs without open-in-view. */
	@Test
	void excluded_listsTheSubmissionPattern() {
		MappedInterceptor openInView = openInView();

		assertEquals("/api/v1/staff/brokerage-agreements/*/draft/submission",
				OpenInViewExceptMediaContentConfig.BROKERAGE_AGREEMENT_SUBMISSION_PATTERN);
		assertFalse(openInView.matches(request("POST",
				"/api/v1/staff/brokerage-agreements/01JAGREEMENT00000000000000/draft/submission")));
		assertTrue(openInView.matches(request("GET", "/api/v1/me")));
	}

	/**
	 * E05-S5 spec S5-D15, PLAN3-D7 (1): the owner's three agreement paths run without open-in-view; so do the staff
	 * records of the owner's paper answer (E05-S11 spec 5.6).
	 */
	@Test
	void excluded_listsTheOwnerAgreementPatterns() {
		MappedInterceptor openInView = openInView();

		assertEquals("/api/v1/me/brokerage-agreements",
				OpenInViewExceptMediaContentConfig.ME_BROKERAGE_AGREEMENTS_PATTERN);
		assertEquals("/api/v1/me/brokerage-agreements/confirmations",
				OpenInViewExceptMediaContentConfig.ME_BROKERAGE_AGREEMENT_CONFIRMATIONS_PATTERN);
		assertEquals("/api/v1/me/brokerage-agreements/*/rejection",
				OpenInViewExceptMediaContentConfig.ME_BROKERAGE_AGREEMENT_REJECTION_PATTERN);
		assertFalse(openInView.matches(request("GET", "/api/v1/me/brokerage-agreements")));
		assertFalse(openInView.matches(request("POST", "/api/v1/me/brokerage-agreements/confirmations")));
		assertFalse(openInView.matches(request("POST",
				"/api/v1/me/brokerage-agreements/01JAGREEMENT00000000000000/rejection")));
		assertFalse(openInView.matches(request("POST",
				"/api/v1/staff/brokerage-agreements/01JAGREEMENT00000000000000/draft")));
		// E05-S11 spec 5.6: the staff record that the owner did not sign; the paper record is on the agreement pattern
		assertEquals("/api/v1/staff/brokerage-agreements/*/owner-refusal",
				OpenInViewExceptMediaContentConfig.BROKERAGE_AGREEMENT_OWNER_REFUSAL_PATTERN);
		assertFalse(openInView.matches(request("POST",
				"/api/v1/staff/brokerage-agreements/01JAGREEMENT00000000000000/owner-refusal")));
		assertFalse(openInView.matches(request("POST", "/api/v1/staff/brokerage-agreements/paper-records")));
		assertTrue(openInView.matches(request("GET", "/api/v1/me")));
	}

	/** E05-S6 spec S6-D18, SD-1: the activation and its refusal run without open-in-view. */
	@Test
	void excluded_listsTheActivationPatterns() {
		MappedInterceptor openInView = openInView();

		assertEquals("/api/v1/staff/brokerage-agreements/*/activation",
				OpenInViewExceptMediaContentConfig.BROKERAGE_AGREEMENT_ACTIVATION_PATTERN);
		assertEquals("/api/v1/staff/brokerage-agreements/*/activation-refusal",
				OpenInViewExceptMediaContentConfig.BROKERAGE_AGREEMENT_ACTIVATION_REFUSAL_PATTERN);
		assertFalse(openInView.matches(request("POST",
				"/api/v1/staff/brokerage-agreements/01JAGREEMENT00000000000000/activation")));
		assertFalse(openInView.matches(request("POST",
				"/api/v1/staff/brokerage-agreements/01JAGREEMENT00000000000000/activation-refusal")));
		assertTrue(openInView.matches(request("GET", "/api/v1/me")));
	}

	/** E05-S7 spec S7-D11, OV-1: the history runs without open-in-view; the list GET is on the collection pattern. */
	@Test
	void excluded_listsTheHistoryPattern() {
		MappedInterceptor openInView = openInView();

		assertEquals("/api/v1/staff/brokerage-agreements/*/history",
				OpenInViewExceptMediaContentConfig.BROKERAGE_AGREEMENT_HISTORY_PATTERN);
		assertFalse(openInView.matches(request("GET",
				"/api/v1/staff/brokerage-agreements/01JAGREEMENT00000000000000/history")));
		assertFalse(openInView.matches(request("GET", "/api/v1/staff/brokerage-agreements")));
		assertTrue(openInView.matches(request("GET", "/api/v1/me")));
	}

	/** E05-S8 spec S8-D15, OV-1: the four stop paths are excluded; the own account keeps open-in-view. */
	@Test
	void stopCommandPaths_excluded() {
		MappedInterceptor openInView = openInView();

		assertEquals("/api/v1/staff/brokerage-agreements/*/suspension",
				OpenInViewExceptMediaContentConfig.BROKERAGE_AGREEMENT_SUSPENSION_PATTERN);
		assertEquals("/api/v1/staff/brokerage-agreements/*/suspension-release",
				OpenInViewExceptMediaContentConfig.BROKERAGE_AGREEMENT_SUSPENSION_RELEASE_PATTERN);
		assertEquals("/api/v1/staff/brokerage-agreements/*/termination",
				OpenInViewExceptMediaContentConfig.BROKERAGE_AGREEMENT_TERMINATION_PATTERN);
		assertEquals("/api/v1/staff/brokerage-agreements/*/cancellation",
				OpenInViewExceptMediaContentConfig.BROKERAGE_AGREEMENT_CANCELLATION_PATTERN);
		for (String operation : List.of("suspension", "suspension-release", "termination", "cancellation")) {
			assertFalse(openInView.matches(request("POST",
					"/api/v1/staff/brokerage-agreements/01JAGREEMENT00000000000000/" + operation)), operation);
		}
		assertTrue(openInView.matches(request("GET", "/api/v1/me")));
	}

	/** E05-S9b spec S9b-D10, OV-1: the record of a photo permission withdrawal is excluded; a path beside it is not. */
	@Test
	void photoConsentWithdrawalPath_excluded() {
		MappedInterceptor openInView = openInView();

		assertEquals("/api/v1/staff/brokerage-agreements/*/photo-consent-withdrawals",
				OpenInViewExceptMediaContentConfig.BROKERAGE_AGREEMENT_PHOTO_CONSENT_WITHDRAWALS_PATTERN);
		assertFalse(openInView.matches(request("POST",
				"/api/v1/staff/brokerage-agreements/01JAGREEMENT00000000000000/photo-consent-withdrawals")));
		assertTrue(openInView.matches(request("POST",
				"/api/v1/staff/brokerage-agreements/01JAGREEMENT00000000000000/photo-consent")));
	}

	/** listing-publish E06-S1 spec E06S1-D11, LC-15: the three listing paths are excluded; the own account keeps it. */
	@Test
	void listingPaths_haveNoEntityManagerBound() {
		MappedInterceptor openInView = openInView();

		assertEquals("/api/v1/staff/listings", OpenInViewExceptMediaContentConfig.LISTINGS_PATTERN);
		assertEquals("/api/v1/staff/listings/*", OpenInViewExceptMediaContentConfig.LISTING_PATTERN);
		assertEquals("/api/v1/staff/listings/by-agreement/*",
				OpenInViewExceptMediaContentConfig.LISTINGS_BY_AGREEMENT_PATTERN);
		assertFalse(openInView.matches(request("POST", "/api/v1/staff/listings")));
		assertFalse(openInView.matches(request("GET", "/api/v1/staff/listings/01JGLISTING000000000000000")));
		assertFalse(openInView.matches(request("GET",
				"/api/v1/staff/listings/by-agreement/01JFAGREEMENT0000000000000")));
		assertTrue(openInView.matches(request("GET", "/api/v1/me")));
	}

	private MappedInterceptor openInView() {
		assertEquals(1, interceptors.size());
		MappedInterceptor mapped = assertInstanceOf(MappedInterceptor.class, interceptors.get(0));
		assertInstanceOf(WebRequestHandlerInterceptorAdapter.class, mapped.getInterceptor());
		return mapped;
	}

	private static MockHttpServletRequest request(String method, String path) {
		MockHttpServletRequest request = new MockHttpServletRequest(method, path);
		request.setRequestURI(path);
		org.springframework.web.util.ServletRequestPathUtils.parseAndCache(request);
		return request;
	}

	private static List<Object> registered() {
		ExposedRegistry registry = new ExposedRegistry();
		new OpenInViewExceptMediaContentConfig(null).addInterceptors(registry);
		return registry.all();
	}

	/** Makes the registered interceptors visible to the test. */
	private static final class ExposedRegistry extends InterceptorRegistry {
		List<Object> all() {
			return getInterceptors();
		}
	}
}
