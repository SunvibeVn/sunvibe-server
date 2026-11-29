package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.handler.WebRequestHandlerInterceptorAdapter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.ServletRequestPathUtils;

import vn.sunvibe.listing.core.presentation.controller.ListingStopController;

/**
 * The five stop paths run without open-in-view (listing-publish E06-S8 spec E06S8-D16, ST-18; PLAN3-D7 (1); ADR-012
 * decision 8): asked of the handler mapping of the running context. The annotations of
 * {@link ListingPublicationOpenInViewTest}, so its context is reused. Pinned before listing-publish E06-S9 (spec section
 * 8.1), which keeps these tests as they are but for the edits its section 8.3 lists.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingStopOpenInViewTest {

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	private RequestMappingHandlerMapping handlerMapping;

	@Test
	void handlerChain_stopPaths_noOpenInView() throws Exception {
		String listing = "/api/v1/staff/listings/01JGLISTING000000000000000";
		Map<String, String> handlers = Map.of(
				"POST " + listing + "/pause", "pause",
				"POST " + listing + "/resumption", "resume",
				"POST " + listing + "/takedown", "takeDown",
				"POST " + listing + "/reinstatement", "reinstate",
				"GET " + listing + "/stops", "stops");
		for (Map.Entry<String, String> expected : handlers.entrySet()) {
			String[] request = expected.getKey().split(" ");
			HandlerExecutionChain chain = chain(request[0], request[1]);
			HandlerMethod handler = assertInstanceOf(HandlerMethod.class, chain.getHandler());
			assertEquals(ListingStopController.class, handler.getBeanType(), expected.getKey());
			assertEquals(expected.getValue(), handler.getMethod().getName(), expected.getKey());
			assertEquals(0, openInViewInterceptors(chain), expected.getKey());
		}
	}

	/** listing-publish E06-S9 spec ST-15, ADR-012 decision 8: the archive command and the archive read, as the stop paths. */
	@Test
	void archivePaths_withoutOpenInView() throws Exception {
		String listing = "/api/v1/staff/listings/01JGLISTING000000000000000";
		Map<String, String> handlers = Map.of(
				"POST " + listing + "/archive", "archive",
				"GET " + listing + "/archive", "archiveRead");
		for (Map.Entry<String, String> expected : handlers.entrySet()) {
			String[] request = expected.getKey().split(" ");
			HandlerExecutionChain chain = chain(request[0], request[1]);
			HandlerMethod handler = assertInstanceOf(HandlerMethod.class, chain.getHandler());
			assertEquals(ListingStopController.class, handler.getBeanType(), expected.getKey());
			assertEquals(expected.getValue(), handler.getMethod().getName(), expected.getKey());
			assertEquals(0, openInViewInterceptors(chain), expected.getKey());
		}
	}

	private HandlerExecutionChain chain(String method, String path) throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest(method, path);
		request.setRequestURI(path);
		ServletRequestPathUtils.parseAndCache(request);
		HandlerExecutionChain chain = handlerMapping.getHandler(request);
		assertNotNull(chain, method + " " + path);
		return chain;
	}

	private static long openInViewInterceptors(HandlerExecutionChain chain) {
		return chain.getInterceptorList().stream().filter(WebRequestHandlerInterceptorAdapter.class::isInstance).count();
	}
}
