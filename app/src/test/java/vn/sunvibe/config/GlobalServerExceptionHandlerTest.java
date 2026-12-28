package vn.sunvibe.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.EOFException;
import java.io.IOException;
import java.sql.SQLException;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.mail.MailSendException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.mail.AuthenticationFailedException;
import tools.jackson.core.exc.JacksonIOException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.shared.constant.error.ErrorCode;
import vn.sunvibe.shared.constant.error.SystemErrorMessage;
import vn.sunvibe.shared.exception.ApplicationException;
import vn.sunvibe.shared.exception.BaseBusinessException;
import vn.sunvibe.shared.exception.ValidationException;
import vn.sunvibe.shared.logging.CorrelationId;

/**
 * The application-wide handler answers with a fixed message code, never the text of the exception or of its cause
 * (.claude/rules/security.md: never return exception messages): those can name a user, a phone number or a SQL detail.
 * For the same reason the log names only the exception classes (no PII in logs).
 */
class GlobalServerExceptionHandlerTest {

	private static final String DETAIL = "user 0901234567 not found";
	private static final String CAUSE_DETAIL = "duplicate key value violates unique constraint \"idx_user_phone\"";
	private static final String CORRELATION_ID = "01J0000000000000000000TEST";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final GlobalServerExceptionHandler handler = new GlobalServerExceptionHandler();
	private final Logger logger = (Logger) LoggerFactory.getLogger(GlobalServerExceptionHandler.class);
	private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
	private Level levelBefore;

	@BeforeEach
	void captureLogs() {
		MDC.put(CorrelationId.MDC_KEY, CORRELATION_ID);
		levelBefore = logger.getLevel();
		logger.setLevel(Level.DEBUG);
		logs.start();
		logger.addAppender(logs);
	}

	@AfterEach
	void releaseLogs() {
		logger.detachAppender(logs);
		logger.setLevel(levelBefore);
		MDC.remove(CorrelationId.MDC_KEY);
	}

	@Test
	void handleBusinessException_message_answers500WithFixedCode() {
		ResponseEntity<?> response = handler.handleBusinessException(
				new TestApplicationException(DETAIL, null));

		assertFixed(response, HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.INTERNAL_ERROR, SystemErrorMessage.INTERNAL_ERROR);
	}

	@Test
	void handleBusinessException_messageAndCause_answers500WithFixedCode() {
		ResponseEntity<?> response = handler.handleBusinessException(
				new TestApplicationException(DETAIL, new SQLException(CAUSE_DETAIL)));

		assertFixed(response, HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.INTERNAL_ERROR, SystemErrorMessage.INTERNAL_ERROR);
	}

	/** The mail server refused the account of the system, not the caller: a failure of the server like any other. */
	@Test
	void mailServerRefusesTheSystemAccount_answers500WithFixedCode() throws Exception {
		MockMvc mvc = MockMvcBuilders.standaloneSetup(new MailingController()).setControllerAdvice(handler).build();

		mvc.perform(post("/mail")).andExpect(status().isInternalServerError()).andExpect(content().string(
				"{\"code\":\"INTERNAL_ERROR\",\"message\":\"" + SystemErrorMessage.INTERNAL_ERROR
						+ "\",\"errors\":[],\"correlationId\":\"" + CORRELATION_ID + "\"}"));
		assertLoggedClassesOnly("AuthenticationFailedException", CORRELATION_ID);
	}

	/** A mail error can quote the address of its recipient, in the exception or in one of its causes. */
	@Test
	void handleGlobalException_mailErrorInTheChain_logsNoStackTrace() {
		handler.handleGlobalException(new IllegalStateException("wrapper", new MailSendException(DETAIL)),
				new MockHttpServletRequest());

		assertLoggedClassesOnly("IllegalStateException", "MailSendException", CORRELATION_ID);
	}

	@Test
	void handleUserNotFoundException_message_answers404WithFixedCode() {
		ResponseEntity<?> response = handler.handleUserNotFoundException(
				new BaseBusinessException("USER_NOT_FOUND", DETAIL));

		assertFixed(response, HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, SystemErrorMessage.RESOURCE_NOT_FOUND);
	}

	@Test
	void handleBusinessException_messageAndCause_logsOnlyTheClassNames() {
		handler.handleBusinessException(new TestApplicationException(DETAIL, new SQLException(CAUSE_DETAIL)));

		assertLoggedClassesOnly("TestApplicationException", "SQLException");
	}

	@Test
	void handleUserNotFoundException_message_logsOnlyTheClassName() {
		handler.handleUserNotFoundException(new BaseBusinessException("USER_NOT_FOUND", DETAIL));

		assertLoggedClassesOnly("BaseBusinessException");
	}

	/** An error the framework raises with a client status keeps it, and its text names the status alone. */
	@ParameterizedTest
	@CsvSource({
			"400, BAD_REQUEST", "401, UNAUTHORIZED", "403, FORBIDDEN", "404, RESOURCE_NOT_FOUND", "405, METHOD_NOT_ALLOWED",
			"409, CONFLICT", "413, CONTENT_TOO_LARGE", "415, UNSUPPORTED_MEDIA_TYPE", "429, TOO_MANY_REQUESTS",
			"499, BAD_REQUEST" })
	void handleGlobalException_clientErrorOfTheFramework_keepsItsStatusAndMessage(int status, String message) {
		ResponseEntity<?> response = handler.handleGlobalException(
				new ResponseStatusException(HttpStatusCode.valueOf(status), DETAIL), new MockHttpServletRequest());

		assertThat(response.getStatusCode().value()).isEqualTo(status);
		assertThat(bodyOf(response).path("message").asString()).isEqualTo(message);
	}

	/** The codes the container's error page gives the same statuses. */
	@ParameterizedTest
	@CsvSource({
			"400, MALFORMED_REQUEST, BAD_REQUEST", "401, UNAUTHORIZED, UNAUTHORIZED", "403, FORBIDDEN, FORBIDDEN",
			"404, NOT_FOUND, RESOURCE_NOT_FOUND", "405, METHOD_NOT_ALLOWED, METHOD_NOT_ALLOWED",
			"409, MALFORMED_REQUEST, CONFLICT", "413, PAYLOAD_TOO_LARGE, CONTENT_TOO_LARGE",
			"415, MALFORMED_REQUEST, UNSUPPORTED_MEDIA_TYPE", "429, RATE_LIMITED, TOO_MANY_REQUESTS",
			"499, MALFORMED_REQUEST, BAD_REQUEST" })
	void handleGlobalException_clientErrorOfTheFramework_hasTheCodeOfItsStatus(int status, String code, String message) {
		ResponseEntity<?> response = handler.handleGlobalException(
				new ResponseStatusException(HttpStatusCode.valueOf(status), DETAIL), new MockHttpServletRequest());

		assertBody(response, code, message);
	}

	@Test
	void handleMalformedRequest_anyBody_answers400WithFixedCode() {
		ResponseEntity<?> response = handler.handleMalformedRequest(
				new HttpMessageNotReadableException(DETAIL, new MockHttpInputMessage(new byte[0])));

		assertFixed(response, HttpStatus.BAD_REQUEST, ErrorCode.MALFORMED_REQUEST, SystemErrorMessage.BAD_REQUEST);
	}

	/** A refused value has had no code here since before ADR-010, and keeps it so. */
	@Test
	void handleBusinessErrors_refusedValue_namesItsFieldAndHasNoCode() {
		ResponseEntity<?> response = handler.handleBusinessErrors(new TestValidationException());

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
		assertThat(bodyOf(response)).isEqualTo(JSON.readTree(
				"{\"message\":\"Validation failed.\",\"errors\":[{\"field\":\"name\",\"message\":\"Name is taken.\"}]}"));
	}

	@Test
	void handleValidationException_invalidField_namesItAndHasNoCode() throws NoSuchMethodException {
		BeanPropertyBindingResult result = new BeanPropertyBindingResult(new Object(), "request");
		result.addError(new FieldError("request", "title", DETAIL, false, null, null, "Title is required."));

		ResponseEntity<?> response = handler.handleValidationException(new MethodArgumentNotValidException(
				new MethodParameter(Object.class.getMethod("equals", Object.class), 0), result));

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
		assertThat(bodyOf(response)).isEqualTo(JSON.readTree(
				"{\"message\":\"Validation failed.\",\"errors\":[{\"field\":\"title\",\"message\":\"Title is required.\"}]}"));
	}

	/** SV-285: also the answer of the property, intake and role endpoints, whose advices leave the rest to this one. */
	static Stream<Exception> givenUpByTheClient() {
		return Stream.of(
				new IOException("Broken pipe"),
				new EOFException(),
				new HttpMessageNotWritableException("Could not write JSON: Broken pipe",
						JacksonIOException.construct(new IOException("Broken pipe"))));
	}

	@ParameterizedTest
	@MethodSource("givenUpByTheClient")
	void handleGlobalException_clientGaveUp_isNotAnErrorAndHasNoBody(Exception abort) {
		ResponseEntity<?> response = handler.handleGlobalException(abort, new MockHttpServletRequest());

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
		assertThat(response.getBody()).as("nobody reads it").isNull();
		ILoggingEvent event = onlyEvent();
		assertThat(event.getLevel()).isEqualTo(Level.DEBUG);
		assertThat(event.getFormattedMessage()).isEqualTo("Client abandoned the request: " + abort.getClass().getName()
				+ " (correlationId=" + CORRELATION_ID + ")");
		assertThat(event.getThrowableProxy()).isNull();
	}

	/** SV-103 (CORE-13): one line, with the stack trace, for a failure that carries no request data. */
	@Test
	void handleGlobalException_unexpected_isLoggedOnceWithTheStackTrace() {
		ResponseEntity<?> response = handler.handleGlobalException(
				new IOException("No space left on device"), new MockHttpServletRequest());

		assertFixed(response, HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.INTERNAL_ERROR, SystemErrorMessage.INTERNAL_ERROR);
		ILoggingEvent event = onlyEvent();
		assertThat(event.getLevel()).isEqualTo(Level.ERROR);
		assertThat(event.getFormattedMessage()).isEqualTo(
				"Unexpected error: java.io.IOException (correlationId=" + CORRELATION_ID + ")");
		assertThat(event.getThrowableProxy()).isNotNull();
	}

	/** SV-103 (CORE-13): a database message quotes the submitted value, in the exception or in one of its causes. */
	@Test
	void handleGlobalException_databaseErrorInTheChain_logsNoStackTrace() {
		handler.handleGlobalException(new IllegalStateException("wrapper", new DataIntegrityViolationException(DETAIL,
				new SQLException(CAUSE_DETAIL))), new MockHttpServletRequest());

		assertLoggedClassesOnly("IllegalStateException", "DataIntegrityViolationException", "SQLException",
				CORRELATION_ID);
	}

	private static JsonNode bodyOf(ResponseEntity<?> response) {
		return JSON.readTree(JSON.writeValueAsString(response.getBody()));
	}

	private ILoggingEvent onlyEvent() {
		assertThat(logs.list).hasSize(1);
		return logs.list.getFirst();
	}

	private void assertLoggedClassesOnly(String... classNames) {
		assertThat(logs.list).hasSize(1);
		ILoggingEvent event = logs.list.getFirst();
		assertThat(event.getFormattedMessage()).contains(classNames)
				.doesNotContain(DETAIL).doesNotContain(CAUSE_DETAIL);
		assertThat(event.getThrowableProxy()).isNull();
	}

	private static void assertFixed(ResponseEntity<?> response, HttpStatus status, String code, String message) {
		assertThat(response.getStatusCode()).isEqualTo(status);
		assertBody(response, code, message);
	}

	/** The whole body (ADR-010): a field more would be a detail that the caller did not get before. */
	private static void assertBody(ResponseEntity<?> response, String code, String message) {
		assertThat(JSON.writeValueAsString(response.getBody())).isEqualTo("{\"code\":\"" + code + "\",\"message\":\""
				+ message + "\",\"errors\":[],\"correlationId\":\"" + CORRELATION_ID + "\"}");
	}

	@RestController
	static class MailingController {

		@PostMapping("/mail")
		void send() throws AuthenticationFailedException {
			throw new AuthenticationFailedException(DETAIL);
		}
	}

	private static final class TestApplicationException extends ApplicationException {
		TestApplicationException(String message, Throwable cause) {
			super(message, cause);
		}
	}

	private static final class TestValidationException extends ValidationException {
		TestValidationException() {
			super("name", "Name is taken.");
		}
	}
}
