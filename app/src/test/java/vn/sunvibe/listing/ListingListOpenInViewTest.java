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

import vn.sunvibe.listing.core.presentation.controller.ListingController;
import vn.sunvibe.listing.core.presentation.controller.ListingHistoryController;
import vn.sunvibe.listing.core.presentation.controller.ListingListController;

/**
 * The internal list and the history run without open-in-view (listing-publish E06-S16a spec 5.5, ST-9; ADR-012 decision
 * 8), asked of the handler mapping of the running context: a GET on the collection reaches the list, a GET on a
 * listing's history the history, and a POST on the collection still the create. The annotations of
 * {@link ListingTakedownOpenInViewTest}, so its context is reused.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingListOpenInViewTest {

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	private RequestMappingHandlerMapping handlerMapping;

	@Test
	void handlerChain_listAndHistory_noOpenInView() throws Exception {
		String collection = "/api/v1/staff/listings";
		Map<String, Class<?>> controllers = Map.of(
				"GET " + collection, ListingListController.class,
				"GET " + collection + "/01JGLISTING000000000000000/history", ListingHistoryController.class,
				"POST " + collection, ListingController.class);
		Map<String, String> handlers = Map.of(
				"GET " + collection, "listings",
				"GET " + collection + "/01JGLISTING000000000000000/history", "history",
				"POST " + collection, "create");
		for (Map.Entry<String, String> expected : handlers.entrySet()) {
			String[] request = expected.getKey().split(" ");
			HandlerExecutionChain chain = chain(request[0], request[1]);
			HandlerMethod handler = assertInstanceOf(HandlerMethod.class, chain.getHandler());
			assertEquals(controllers.get(expected.getKey()), handler.getBeanType(), expected.getKey());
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
