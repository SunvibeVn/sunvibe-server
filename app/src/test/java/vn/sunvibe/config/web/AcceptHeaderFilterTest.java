package vn.sunvibe.config.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.annotation.OrderUtils;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import vn.sunvibe.auth.core.infrastructure.security.ratelimit.RateLimitFilter;

/** What is left of the header; the answers over HTTP are in {@code ErrorAnswerAcceptApiTest}. */
class AcceptHeaderFilterTest {

	@ParameterizedTest
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			application/json                                        | application/json
			*/*                                                     | */*
			application/json, text/plain;q=0.9, */*;q=0.001         | application/json,text/plain;q=0.9,*/*;q=0.001
			application/json;q=0                                    | application/json;q=0.0
			application/json;Q=0.5                                  | application/json;q=0.5
			application/json;Q=2, text/html;Q=-1                    | application/json,text/html;q=0.0
			application/json;q=1;a=b;text="of the, caller"          | application/json
			application/json;charset=utf-8                          | application/json;charset=UTF-8
			application/json;charset='latin1';q=0.5                 | application/json;charset=ISO-8859-1;q=0.5
			application/json, application/json                      | application/json,application/json
			``                                                      | ``
			json                                                    | unreadable
			application/json;q=2                                    | unreadable
			application/json;Q=text                                 | unreadable
			application/json;charset=text                           | unreadable
			""")
	void header_isReadAsTypeCharacterSetAndQuality(String sent, String read) throws Exception {
		assertEquals(List.of(read), after(sent));
	}

	@Test
	void severalLines_areOneList() throws Exception {
		assertEquals(List.of("text/html,application/json;q=0.5"), after("text/html", "application/json;q=0.5"));
	}

	@Test
	void everyOtherHeader_andARequestWithoutThisOne_stayAsTheyAre() throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.addHeader("Accept-Language", "vi;a=b");
		assertSame(request, filtered(request));

		request.addHeader("Accept", "*/*;a=b");
		HttpServletRequest filtered = filtered(request);
		assertEquals("vi;a=b", filtered.getHeader("Accept-Language"));
		assertEquals("*/*", filtered.getHeader("accept"));
		assertNull(filtered.getHeader("Origin"));
	}

	@Test
	void errorDispatch_isReadTheSameWay() throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setDispatcherType(DispatcherType.ERROR);
		request.addHeader("Accept", "*/*;a=b");

		assertEquals("*/*", filtered(request).getHeader("Accept"));
	}

	@Test
	void order_afterTheCleaningOfTheHeadersAndBeforeTheRateLimit() {
		int order = OrderUtils.getOrder(AcceptHeaderFilter.class);

		assertTrue(order > OrderUtils.getOrder(RequestHeaderCleaningFilter.class));
		assertTrue(order < OrderUtils.getOrder(RateLimitFilter.class));
	}

	private static List<String> after(String... lines) throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest();
		for (String line : lines) {
			request.addHeader("Accept", line);
		}
		return Collections.list(filtered(request).getHeaders("Accept"));
	}

	private static HttpServletRequest filtered(MockHttpServletRequest request) throws Exception {
		MockFilterChain chain = new MockFilterChain();
		new AcceptHeaderFilter().doFilter(request, new MockHttpServletResponse(), chain);
		return (HttpServletRequest) chain.getRequest();
	}
}
