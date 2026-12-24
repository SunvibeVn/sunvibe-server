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
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.util.InvalidMimeTypeException;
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

	/** An operation that names its forms fails this way when the caller takes them only in a character set it does not write. */
	@Test
	void characterSetTheAnswerIsNotWrittenIn_is406(CapturedOutput output) {
		assertNotNull(resolve(response, "application/json;Charset=" + QUOTED, new HttpMessageNotWritableException(QUOTED)));

		assertEquals(406, response.getStatus());
		assertThat(output.toString()).contains("HttpMessageNotWritableException (406)").doesNotContain(QUOTED);
	}

	/** Spring compares fifty matches at most, and its message quotes them. */
	@Test
	void listTooLongToCompare_is406(CapturedOutput output) {
		String list = "*/*;q=0.5,".repeat(16) + "*/*";
		assertNotNull(resolve(response, list, new InvalidMimeTypeException(QUOTED, "Too many elements")));

		assertEquals(406, response.getStatus());
		assertThat(output.toString()).contains("InvalidMimeTypeException (406)").doesNotContain(QUOTED);
	}

	/** Sixteen entries never have more than fifty matches, so the type that could not be read is not the caller's. */
	@Test
	void typeOfTheServerThatCannotBeRead_goesToTheOtherHandlers() {
		assertNull(resolve(response, null, new InvalidMimeTypeException("x", "no slash")));
		assertNull(resolve(response, "*/*;q=0.5,".repeat(15) + "*/*", new InvalidMimeTypeException("x", "no slash")));
		assertEquals(200, response.getStatus());
	}

	/** A fault of the server: no character set was asked for, or the writing itself failed. */
	@Test
	void answerThatCannotBeWritten_goesToTheOtherHandlers() {
		assertNull(resolve(response, null, new HttpMessageNotWritableException("no converter")));
		assertNull(resolve(response, "application/json", new HttpMessageNotWritableException("no converter")));
		assertNull(resolve(response, "application/json;charset=UTF-8", new HttpMessageNotWritableException("no converter")));
		assertNull(resolve(response, "application/json;charset=utf-16",
				new HttpMessageNotWritableException("a getter failed", new IllegalStateException())));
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
		return resolve(answer, null, e);
	}

	private ModelAndView resolve(MockHttpServletResponse answer, String accept, Exception e) {
		MockHttpServletRequest request = new MockHttpServletRequest();
		if (accept != null) {
			request.addHeader("Accept", accept);
		}
		return handler.resolveException(request, answer, null, e);
	}
}
