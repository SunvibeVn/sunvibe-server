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

import vn.sunvibe.listing.core.presentation.controller.ListingReportController;

/**
 * The anonymous report runs without open-in-view (listing-detail E07-S2 spec E07S2-D13; ADR-012 decision 8): no
 * entity manager is bound to the request, so a pooled connection is held only inside the service's transaction. Asked of
 * the handler mapping of the running context, as {@link ListingPublicOpenInViewTest} asks it; its annotations, so its
 * context is reused.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingReportOpenInViewTest {

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	private RequestMappingHandlerMapping handlerMapping;

	@Test
	void submit_post_noEntityManagerBound() throws Exception {
		String path = "/api/v1/public/listing-reports";
		MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
		request.setRequestURI(path);
		ServletRequestPathUtils.parseAndCache(request);

		HandlerExecutionChain chain = handlerMapping.getHandler(request);

		assertNotNull(chain, "POST " + path);
		HandlerMethod handler = assertInstanceOf(HandlerMethod.class, chain.getHandler());
		assertEquals(ListingReportController.class, handler.getBeanType());
		assertEquals("submit", handler.getMethod().getName());
		assertEquals(0, chain.getInterceptorList().stream()
				.filter(WebRequestHandlerInterceptorAdapter.class::isInstance).count());
	}
}
