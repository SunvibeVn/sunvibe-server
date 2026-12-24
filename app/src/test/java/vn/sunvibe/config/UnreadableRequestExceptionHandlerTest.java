package vn.sunvibe.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.apache.tomcat.util.http.InvalidParameterException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.web.servlet.ModelAndView;

/** What the handler takes and what it leaves to the others; the answer itself is in {@link UnreadableParametersApiTest}. */
@ExtendWith(OutputCaptureExtension.class)
class UnreadableRequestExceptionHandlerTest {

	private static final String QUOTED = "zqmarker";

	private final UnreadableRequestExceptionHandler handler = new UnreadableRequestExceptionHandler();
	private final MockHttpServletResponse response = new MockHttpServletResponse();

	@Test
	void refusalOfTheContainerOrTheFirewall_is400AndLogsTheClassOnly(CapturedOutput output) {
		for (Exception refusal : new Exception[] {
				new InvalidParameterException(QUOTED, new IllegalArgumentException(QUOTED)),
				new RequestRejectedException(QUOTED) }) {
			MockHttpServletResponse answer = new MockHttpServletResponse();

			ModelAndView view = handler.resolveException(new MockHttpServletRequest(), answer, null, refusal);

			assertNotNull(view);
			assertTrue(view.isEmpty());
			assertEquals(400, answer.getStatus());
			assertNull(answer.getErrorMessage());
			assertThat(output.toString()).contains("it cannot be read: " + refusal.getClass().getSimpleName());
		}
		assertThat(output.toString()).doesNotContain(QUOTED);
	}

	/** The answer has begun, so it stays as it is, and no other handler gets the exception to log. */
	@Test
	void answerThatHasBegun_isLeftAlone() {
		response.setCommitted(true);

		ModelAndView view = handler.resolveException(new MockHttpServletRequest(), response, null,
				new InvalidParameterException(QUOTED));

		assertNotNull(view);
		assertEquals(200, response.getStatus());
	}

	/** Their own superclasses included: a server fault stays a server fault. */
	@Test
	void anyOtherException_goesToTheOtherHandlers() {
		for (Exception other : new Exception[] { new IllegalStateException(), new IllegalArgumentException(),
				new RuntimeException(new InvalidParameterException(QUOTED)) }) {
			assertNull(handler.resolveException(new MockHttpServletRequest(), response, null, other));
		}
		assertFalse(response.isCommitted());
		assertEquals(200, response.getStatus());
	}
}
