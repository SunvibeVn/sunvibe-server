package vn.sunvibe.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.servlet.ModelAndView;

/** What the handler takes and what it leaves to the others; the answers over HTTP are in {@link ErrorAnswerAcceptApiTest}. */
@ExtendWith(OutputCaptureExtension.class)
class NotAcceptableExceptionHandlerTest {

	private static final String QUOTED = "zqmarker";

	private final NotAcceptableExceptionHandler handler = new NotAcceptableExceptionHandler();
	private final MockHttpServletResponse response = new MockHttpServletResponse();

	@Test
	void notAcceptable_is406WithTheFormsOfTheOperation() {
		ModelAndView view = resolve(response, new HttpMediaTypeNotAcceptableException(
				List.of(MediaType.APPLICATION_JSON, MediaType.valueOf("application/*+json"))));

		assertNotNull(view);
		assertTrue(view.isEmpty());
		assertEquals(406, response.getStatus());
		assertEquals("application/json, application/*+json", response.getHeader("Accept"));
	}

	/** Spring's message about a header it cannot read quotes it. */
	@Test
	void unreadableHeader_is406AndLogsTheClassOnly(CapturedOutput output) {
		resolve(response, new HttpMediaTypeNotAcceptableException("Could not parse 'Accept' header " + QUOTED));

		assertEquals(406, response.getStatus());
		assertNull(response.getErrorMessage());
		assertThat(output.toString()).contains("HttpMediaTypeNotAcceptableException (406)").doesNotContain(QUOTED);
	}

	/** The answer has begun, so it stays as it is, and no other handler gets the exception to log. */
	@Test
	void answerThatHasBegun_isLeftAlone() {
		response.setCommitted(true);

		assertNotNull(resolve(response, new HttpMediaTypeNotAcceptableException(List.of(MediaType.APPLICATION_JSON))));
		assertEquals(200, response.getStatus());
	}

	@Test
	void anyOtherException_goesToTheOtherHandlers() {
		for (Exception other : List.of(new IllegalStateException(),
				new HttpMediaTypeNotSupportedException(MediaType.TEXT_PLAIN, List.of(MediaType.APPLICATION_JSON)),
				new RuntimeException(new HttpMediaTypeNotAcceptableException(List.of(MediaType.APPLICATION_JSON))))) {
			assertNull(resolve(response, other));
		}
		assertFalse(response.isCommitted());
		assertEquals(200, response.getStatus());
	}

	private ModelAndView resolve(MockHttpServletResponse answer, Exception e) {
		return handler.resolveException(new MockHttpServletRequest(), answer, null, e);
	}
}
