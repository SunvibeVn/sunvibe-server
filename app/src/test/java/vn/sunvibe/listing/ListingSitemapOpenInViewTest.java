package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.List;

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
 * The sitemap feed runs without open-in-view (listing-detail E07-S4 spec 5.2; ADR-012 decision 8), by the pattern of the
 * one-listing read, which its path matches: asked of the handler mapping of the running context. The annotations of
 * {@link ListingPublicOpenInViewTest}, so its context is reused.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingSitemapOpenInViewTest {

	private static final String FEED = "/api/v1/public/listings/sitemap-entries";

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	private RequestMappingHandlerMapping handlerMapping;

	@Test
	void handlerChain_sitemapFeed_noOpenInView() throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", FEED);
		request.setRequestURI(FEED);
		ServletRequestPathUtils.parseAndCache(request);
		HandlerExecutionChain chain = handlerMapping.getHandler(request);
		assertNotNull(chain);
		HandlerMethod handler = assertInstanceOf(HandlerMethod.class, chain.getHandler());

		assertEquals(List.of("ListingSitemapController", "0"), List.of(handler.getBeanType().getSimpleName(),
				String.valueOf(chain.getInterceptorList().stream()
						.filter(WebRequestHandlerInterceptorAdapter.class::isInstance).count())));
	}
}
