package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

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

	private static final String WITHDRAWALS = "/api/v1/staff/owner-leads/01LEAD/inventory-intake/landlord-withdrawals";

	private static boolean reachesTheApplication(String method, String uri) throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		new IntakeEnabledFilter(JSON, false, false).doFilter(new MockHttpServletRequest(method, uri), response, chain);

		assertEquals(chain.getRequest() == null ? 404 : 200, response.getStatus());
		return chain.getRequest() != null;
	}

	/** A landlord may withdraw at any time (property-create BR-30). */
	@ParameterizedTest
	@ValueSource(strings = { "GET", "POST" })
	void intakeOff_withdrawals_passTheRequestOn(String method) throws Exception {
		assertTrue(reachesTheApplication(method, WITHDRAWALS));
	}

	@ParameterizedTest
	@ValueSource(strings = { WITHDRAWALS + "/", WITHDRAWALS + "/x", WITHDRAWALS + "%2Fx", WITHDRAWALS + "x",
			"/api/v1/staff/owner-leads/01LEAD/inventory-intake/completion/landlord-withdrawals",
			"/api/v1/staff/owner-leads/01LEAD/inventory-intake/landlord", "/api/v1/staff/inventory-cases/landlord-withdrawals" })
	void intakeOff_pathsBesideWithdrawals_answer404(String uri) throws Exception {
		for (String method : List.of("GET", "POST")) {
			assertFalse(reachesTheApplication(method, uri), method + " " + uri);
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "PUT", "PATCH", "DELETE", "HEAD" })
	void intakeOff_otherMethodsOfWithdrawals_answer404(String method) throws Exception {
		assertFalse(reachesTheApplication(method, WITHDRAWALS));
	}

	private static MockHttpServletRequest create(String uri) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
		request.setCharacterEncoding("UTF-16");
		return request;
	}
}
