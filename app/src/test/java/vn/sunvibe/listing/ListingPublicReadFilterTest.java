package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.FilterChain;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.listing.core.presentation.filter.ListingPublicReadFilter;
import vn.sunvibe.shared.logging.CorrelationId;

/**
 * The filter of the anonymous public path (listing-publish E06-S7 spec E06S7-D7, D8; criterion PB-13; Review Focus 1):
 * matched on {@code ListingPublicController.PATH} as MVC and Security match it, GET only. It sets {@code Cache-Control:
 * no-store} on every answer of the path; with the switch off, or a code that is not well formed, it writes the one 404
 * body itself and never calls the chain, so no controller, transaction or connection is reached. Built by hand, as
 * {@code OwnerIntakeEnabledFilterTest} builds its filter.
 */
class ListingPublicReadFilterTest {

	private static final String CORRELATION_ID = "01J0000000000000000000TEST";
	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final String PATH = "/api/v1/public/listings/";
	private static final String CODE = "TD-2345-6789";
	private static final String LIST_PATH = "/api/v1/public/listings";
	private static final String FEED_PATH = "/api/v1/public/listings/sitemap-entries";

	/** A chain that fails the test when the filter calls it. */
	private static final FilterChain NEVER = (request, response) -> {
		throw new AssertionError("the chain must not be called");
	};

	@BeforeEach
	void setUp() {
		MDC.put(CorrelationId.MDC_KEY, CORRELATION_ID);
	}

	@AfterEach
	void tearDown() {
		MDC.remove(CorrelationId.MDC_KEY);
	}

	/** PB-13: the switch off, a well-formed code: the one 404 body with no-store, the chain never called. */
	@Test
	void doFilter_switchOffWellFormedCode_notFoundNoStoreNoChain() throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();

		new ListingPublicReadFilter(JSON, false).doFilter(get(PATH + CODE), response, NEVER);

		assertNotFound(response);
	}

	/** PB-13, Review Focus 1: the switch on, a code not of the code's form: the same, the chain never called. */
	@ParameterizedTest
	@ValueSource(strings = { "td-abcd-efgh", "TD-ABCD-EFG", "TD-IOIO-2345", "TD-ABCD-EFGHJ", "x" })
	void doFilter_switchOnMalformedCode_notFoundNoStoreNoChain(String code) throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();

		new ListingPublicReadFilter(JSON, true).doFilter(get(PATH + code), response, NEVER);

		assertNotFound(response);
	}

	/** Review Focus 1: a 10,000-character code segment answers the one 404 without the chain. */
	@Test
	void doFilter_switchOnVeryLongSegment_notFoundNoChain() throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();

		new ListingPublicReadFilter(JSON, true).doFilter(get(PATH + "T".repeat(10_000)), response, NEVER);

		assertNotFound(response);
	}

	/** PB-13: a well-formed code reaches the chain with no-store already set. */
	@Test
	void doFilter_switchOnWellFormedCode_chainWithNoStore() throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		new ListingPublicReadFilter(JSON, true).doFilter(get(PATH + CODE), response, chain);

		assertNotNull(chain.getRequest());
		assertEquals("no-store", response.getHeader("Cache-Control"));
		assertEquals(200, response.getStatus());
	}

	/** Review Focus 1: a percent-encoded well-formed code is read as MVC decodes it, so it passes. */
	@Test
	void doFilter_switchOnEncodedWellFormedCode_chainAsMvcDecodesIt() throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		new ListingPublicReadFilter(JSON, true).doFilter(get(PATH + "TD-ABCD-EFG%48"), response, chain);

		assertNotNull(chain.getRequest());
		assertEquals("no-store", response.getHeader("Cache-Control"));
	}

	/** PB-13: other paths, and another method on either public path, pass untouched, the switch off. */
	@Test
	void doFilter_otherPathsAndMethods_untouched() throws Exception {
		List<String> touched = new ArrayList<>();
		for (MockHttpServletRequest request : new MockHttpServletRequest[] {
				get("/api/v1/public/provinces"), get(PATH + CODE + "/photos"), request("POST", "/api/v1/public/listings"),
				request("POST", PATH + CODE), request("PUT", PATH + CODE) }) {
			MockHttpServletResponse response = new MockHttpServletResponse();
			MockFilterChain chain = new MockFilterChain();

			new ListingPublicReadFilter(JSON, false).doFilter(request, response, chain);

			if (chain.getRequest() == null || response.getHeader("Cache-Control") != null
					|| response.getStatus() != 200) {
				touched.add(request.getMethod() + " " + request.getRequestURI());
			}
		}

		assertEquals(List.of(), touched);
	}

	/** listing-search E07-S13 spec E07S13-D11: the list GET with the switch off answers the one 404, the chain not called. */
	@Test
	void doFilter_listGetSwitchOff_notFoundNoStoreNoChain() throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();

		new ListingPublicReadFilter(JSON, false).doFilter(get(LIST_PATH), response, NEVER);

		assertNotFound(response);
	}

	/** E07S13-D11: the list GET with the switch on reaches the chain with no-store already set. */
	@Test
	void doFilter_listGetSwitchOn_chainWithNoStore() throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		new ListingPublicReadFilter(JSON, true).doFilter(get(LIST_PATH), response, chain);

		assertNotNull(chain.getRequest());
		assertEquals("no-store", response.getHeader("Cache-Control"));
		assertEquals(200, response.getStatus());
	}

	/**
	 * E07S13-D11 (SV-338 (1)), Review Focus 5: HEAD of either public path, the switch on or off, a code of the code's form
	 * or not: 405, {@code Allow: GET}, no-store, an empty body, the chain never called.
	 */
	@ParameterizedTest
	@CsvSource({
			"/api/v1/public/listings, false",
			"/api/v1/public/listings, true",
			"/api/v1/public/listings/TD-2345-6789, false",
			"/api/v1/public/listings/TD-2345-6789, true",
			"/api/v1/public/listings/td-abcd-efgh, true" })
	void doFilter_headEitherPathEitherSwitch_methodNotAllowedNoBodyNoChain(String path, boolean enabled)
			throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();

		new ListingPublicReadFilter(JSON, enabled).doFilter(request("HEAD", path), response, NEVER);

		assertEquals(405, response.getStatus());
		assertEquals("GET", response.getHeader("Allow"));
		assertEquals("no-store", response.getHeader("Cache-Control"));
		assertEquals(0, response.getContentAsByteArray().length);
	}

	/** listing-detail E07-S4 spec E07S4-D12: the sitemap feed with the switch off answers the one 404, no chain. */
	@Test
	void doFilter_sitemapFeedSwitchOff_notFoundNoStoreNoChain() throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();

		new ListingPublicReadFilter(JSON, false).doFilter(get(FEED_PATH), response, NEVER);

		assertNotFound(response);
	}

	/** E07S4-D12: the sitemap feed is no code, and with the switch on reaches the chain with no-store already set. */
	@Test
	void doFilter_sitemapFeedSwitchOn_chainWithNoStore() throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		new ListingPublicReadFilter(JSON, true).doFilter(get(FEED_PATH), response, chain);

		assertNotNull(chain.getRequest());
		assertEquals("no-store", response.getHeader("Cache-Control"));
		assertEquals(200, response.getStatus());
	}

	/** listing-detail E07-S4 spec 4.1: HEAD of the feed as of the other two paths, the switch on or off. */
	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void doFilter_sitemapFeedHead_methodNotAllowedNoBodyNoChain(boolean enabled) throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();

		new ListingPublicReadFilter(JSON, enabled).doFilter(request("HEAD", FEED_PATH), response, NEVER);

		assertEquals(405, response.getStatus());
		assertEquals("GET", response.getHeader("Allow"));
		assertEquals("no-store", response.getHeader("Cache-Control"));
		assertEquals(0, response.getContentAsByteArray().length);
	}

	private static void assertNotFound(MockHttpServletResponse response) throws Exception {
		assertEquals(404, response.getStatus());
		assertEquals("no-store", response.getHeader("Cache-Control"));
		JsonNode body = JSON.readTree(response.getContentAsString(StandardCharsets.UTF_8));
		assertEquals("NOT_FOUND", body.path("code").asString());
		assertEquals("The resource was not found.", body.path("message").asString());
		assertEquals(0, body.path("errors").size());
		assertEquals(CORRELATION_ID, body.path("correlationId").asString());
	}

	private static MockHttpServletRequest get(String uri) {
		return request("GET", uri);
	}

	private static MockHttpServletRequest request(String method, String uri) {
		MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
		request.setRequestURI(uri);
		return request;
	}
}
