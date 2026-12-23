package vn.sunvibe.brokerage.core.presentation.exception;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import tools.jackson.core.exc.JacksonIOException;
import vn.sunvibe.shared.constant.error.ErrorCode;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.shared.dto.response.error.ValidationError;
import vn.sunvibe.shared.logging.CorrelationId;

import java.io.EOFException;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * SV-285: a client that closed the connection is no server error on the brokerage agreement endpoints either. What counts as
 * that is held by {@code ApiErrorSupportClientDisconnectTest}; here, that this handler asks it.
 */
class BrokerageExceptionHandlerDisconnectTest {

    private static final String CORRELATION_ID = "01J0000000000000000000TEST";

    private final BrokerageExceptionHandler handler = new BrokerageExceptionHandler();
    private final Logger logger = (Logger) LoggerFactory.getLogger(BrokerageExceptionHandler.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Level levelBefore;

    @BeforeEach
    void setUp() {
        MDC.put(CorrelationId.MDC_KEY, CORRELATION_ID);
        levelBefore = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(logs);
        logger.setLevel(levelBefore);
        MDC.remove(CorrelationId.MDC_KEY);
    }

    /** The connection closed while the request was read, or while the JSON answer was written. */
    static Stream<Exception> givenUpByTheClient() {
        return Stream.of(new IOException("Broken pipe"), new EOFException(), cutJson(new IOException("Broken pipe")));
    }

    @ParameterizedTest
    @MethodSource("givenUpByTheClient")
    void handleUnexpected_clientGaveUp_isNotAnErrorAndHasNoBody(Exception abort) throws Exception {
        ResponseEntity<ErrorResponse<ValidationError>> response = handler.handleUnexpected(abort);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertNull(response.getBody(), "nobody reads it, and the response may already be committed");
        assertOneLine(Level.DEBUG, "The client left a brokerage agreement request: " + abort.getClass().getName());
    }

    /** A full disk, and a stalled client that the server gave up (SV-268 D-8), in both shapes. */
    static Stream<Exception> notGivenUpByTheClient() {
        IOException timeout = new AsyncRequestNotUsableException("Response not usable", new SocketTimeoutException());
        return Stream.of(new IOException("No space left on device"), timeout, cutJson(timeout));
    }

    @ParameterizedTest
    @MethodSource("notGivenUpByTheClient")
    void handleUnexpected_otherIoFailure_isStillAnError(Exception failure) throws Exception {
        ResponseEntity<ErrorResponse<ValidationError>> response = handler.handleUnexpected(failure);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals(ErrorCode.INTERNAL_ERROR, response.getBody().code());
        assertOneLine(Level.ERROR, "Unexpected error in brokerage agreement eligibility: "
                + failure.getClass().getName());
    }

    private void assertOneLine(Level level, String text) {
        assertEquals(1, logs.list.size());
        ILoggingEvent event = logs.list.get(0);
        assertEquals(level, event.getLevel());
        assertEquals(text + " (correlationId=" + CORRELATION_ID + ")", event.getFormattedMessage());
        assertNull(event.getThrowableProxy(), "no stack trace: it can carry request data");
    }

    private static Exception cutJson(IOException failure) {
        return new HttpMessageNotWritableException("Could not write JSON: " + failure.getMessage(),
                JacksonIOException.construct(failure));
    }
}
