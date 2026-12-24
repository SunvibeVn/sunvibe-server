package vn.sunvibe.config.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.annotation.Order;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.auth.core.infrastructure.security.ratelimit.RateLimitFilter;

/** Which paths pass; the answer through the whole application is in {@code UnreadableParametersApiTest}. */
class UnreadablePathFilterTest {

	private final UnreadablePathFilter filter = new UnreadablePathFilter(JsonMapper.builder().build());
	private final MockHttpServletResponse response = new MockHttpServletResponse();
	private final MockFilterChain chain = new MockFilterChain();

	@ParameterizedTest
	@ValueSource(strings = { "/", "/api/v1/public/provinces", "/a;b=%41", "/a;b=%C3%A0/c", "/a;", "/a%20b", "/%C3%28", "//a" })
	void readablePath_passesUnchanged(String path) throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", path);

		filter.doFilter(request, response, chain);

		assertSame(request, chain.getRequest());
		assertSame(response, chain.getResponse());
		assertEquals(200, response.getStatus());
	}

	@ParameterizedTest
	@ValueSource(strings = { "/a;%zz", "/a;b=%", "/a;b=%f", "/a;b=1;c=%-1/d" })
	void unreadablePath_isAnsweredHere(String path) throws Exception {
		filter.doFilter(new MockHttpServletRequest("GET", path), response, chain);

		assertNull(chain.getRequest());
		assertEquals(400, response.getStatus());
		assertThat(response.getContentType()).startsWith("application/json");
		assertThat(response.getContentAsString()).contains("\"code\":\"MALFORMED_REQUEST\"").doesNotContain("%");
	}

	/** The rate limit reads the path too, and the answer carries the correlation id. */
	@Test
	void runsBetweenTheCorrelationIdAndTheRateLimit() {
		assertThat(order(UnreadablePathFilter.class)).isGreaterThan(order(CorrelationIdFilter.class))
				.isLessThan(order(RateLimitFilter.class));
	}

	private static int order(Class<?> filter) {
		return filter.getAnnotation(Order.class).value();
	}
}
