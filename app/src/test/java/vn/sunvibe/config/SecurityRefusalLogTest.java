package vn.sunvibe.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.shared.logging.CorrelationId;
import vn.sunvibe.shared.security.AuthenticatedUser;

/**
 * SV-103 (CORE-06): anyone can send any path without signing in, so the chain's 401 and 403 log a fixed event, the
 * method, the correlation id and (403) the caller's user id, never the path.
 */
class SecurityRefusalLogTest {

	private static final String CORRELATION_ID = "01J0000000000000000000TEST";
	private static final String USER_ID = "01USER00000000000000000000";
	private static final String PATH = "/api/v1/call-0905123456-now";

	private final SecurityConfig config = new SecurityConfig(null, null);
	private final JsonMapper jsonMapper = JsonMapper.builder().build();
	private final Logger logger = (Logger) LoggerFactory.getLogger(SecurityConfig.class);
	private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

	@BeforeEach
	void captureLogs() {
		MDC.put(CorrelationId.MDC_KEY, CORRELATION_ID);
		logs.start();
		logger.addAppender(logs);
	}

	@AfterEach
	void releaseLogs() {
		logger.detachAppender(logs);
		MDC.remove(CorrelationId.MDC_KEY);
		SecurityContextHolder.clearContext();
	}

	@Test
	void unauthorized_logsAFixedEventWithoutThePath() throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();

		config.authenticationEntryPoint(jsonMapper).commence(new MockHttpServletRequest("GET", PATH), response,
				new InsufficientAuthenticationException("no token"));

		assertThat(response.getStatus()).isEqualTo(401);
		assertOnlyLine("Unauthorized GET request (correlationId=" + CORRELATION_ID + ")");
	}

	@Test
	void forbidden_logsTheCallerWithoutThePath() throws Exception {
		AuthenticatedUser caller = () -> USER_ID;
		SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(caller, null));
		MockHttpServletResponse response = new MockHttpServletResponse();

		config.accessDeniedHandler(jsonMapper).handle(new MockHttpServletRequest("GET", PATH), response,
				new AccessDeniedException("role"));

		assertThat(response.getStatus()).isEqualTo(403);
		assertOnlyLine("Access denied to a GET request (userId=" + USER_ID + ", correlationId="
				+ CORRELATION_ID + ")");
	}

	private void assertOnlyLine(String expected) {
		assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage).containsExactly(expected);
	}
}
