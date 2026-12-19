package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;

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

/**
 * The code lookup runs without open-in-view (listing-detail E07-S15b spec 4.6, E07S15b-D11; ST-6; ADR-012 decision 8),
 * asked of the handler mapping of the running context: a GET on {@code /api/v1/staff/listings/code-lookup} reaches the
 * lookup, not the listing read, and no open-in-view interceptor applies. The handler is compared by name, so the test
 * compiles before the controller exists. The annotations of {@link ListingListOpenInViewTest}, so its context is reused.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingCodeLookupOpenInViewTest {

	private static final String PATH = "/api/v1/staff/listings/code-lookup";

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	private RequestMappingHandlerMapping handlerMapping;

	@Test
	void handlerChain_codeLookup_noOpenInView() throws Exception {
		HandlerExecutionChain chain = chain("GET", PATH);
		HandlerMethod handler = assertInstanceOf(HandlerMethod.class, chain.getHandler());

		assertEquals("vn.sunvibe.listing.core.presentation.controller.ListingCodeLookupController",
				handler.getBeanType().getName());
		assertEquals("lookup", handler.getMethod().getName());
		assertEquals(0, openInViewInterceptors(chain));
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
