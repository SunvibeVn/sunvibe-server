package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.property.core.presentation.filter.IntakeEnabledFilter;

/**
 * The closed legacy create is matched as Spring MVC and Spring Security match its path (SV-217): decoded as UTF-8
 * whatever charset the client names, and without matrix parameters.
 */
class IntakeEnabledFilterTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@ParameterizedTest
	@ValueSource(strings = { "/api/v1/properties", "/api/v1/propertie%73", "/api/v1/properties;x=1" })
	void directCreateOff_everyFormOfThePath_answers404(String uri) throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		new IntakeEnabledFilter(JSON, false, false).doFilter(create(uri), response, chain);

		assertNull(chain.getRequest(), "the request must not reach the application");
		assertEquals(404, response.getStatus());
	}

	@Test
	void directCreateOn_passesTheRequestOn() throws Exception {
		MockFilterChain chain = new MockFilterChain();

		new IntakeEnabledFilter(JSON, false, true).doFilter(create("/api/v1/properties"), new MockHttpServletResponse(),
				chain);

		assertNotNull(chain.getRequest());
	}

	private static MockHttpServletRequest create(String uri) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
		request.setCharacterEncoding("UTF-16");
		return request;
	}
}
