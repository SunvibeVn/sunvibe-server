package vn.sunvibe.shared.exception;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpOutputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;

import tools.jackson.databind.json.JsonMapper;

/**
 * SV-285: what counts as the client giving a request up. The JSON cases run Spring's own converter against a
 * connection that fails, so they hold the exception a cut answer really raises.
 */
class ApiErrorSupportClientDisconnectTest {

    record Line(int no, String text) {
    }

    record Answer(List<Line> lines) {
    }

    /** A row whose value cannot be read: a server fault, although its message and cause look like a closed socket. */
    static final class LostDatabaseRow {
        public String getName() {
            throw new IllegalStateException("could not read the row", new IOException("Broken pipe"));
        }
    }

    /** One answer that fits the writer's buffer, and one cut in the middle of a nested value. */
    @ParameterizedTest
    @ValueSource(ints = {1, 5_000})
    void jsonAnswerCutByTheClient_isADisconnect(int lines) {
        Exception cut = writeJson(answer(lines), new IOException("Broken pipe"));

        assertInstanceOf(HttpMessageNotWritableException.class, cut);
        assertTrue(ApiErrorSupport.isClientDisconnect(cut), () -> cut + " caused by " + cut.getCause());
    }

    @Test
    void jsonAnswerStoppedByAnotherIoFailure_isNotADisconnect() {
        assertFalse(ApiErrorSupport.isClientDisconnect(
                writeJson(answer(5_000), new IOException("No space left on device"))));
    }

    @Test
    void jsonAnswerWithAnUnreadableValue_isNotADisconnect() {
        assertFalse(ApiErrorSupport.isClientDisconnect(writeJson(new LostDatabaseRow(), null)));
    }

    @Test
    void ioFailureOfAClosedConnection_isADisconnect() {
        assertTrue(ApiErrorSupport.isClientDisconnect(new IOException("Broken pipe")));
        assertTrue(ApiErrorSupport.isClientDisconnect(new IOException("Connection reset by peer")));
        assertTrue(ApiErrorSupport.isClientDisconnect(new EOFException()));
    }

    @Test
    void otherIoFailure_isNotADisconnect() {
        assertFalse(ApiErrorSupport.isClientDisconnect(new IOException("No space left on device")));
    }

    /** SV-268 D-8: a stalled client the server held until its write timeout is still connected. */
    @Test
    void writeTimeoutOfAStalledClient_isNotADisconnect() {
        // Spring takes this type for a disconnect by its name, as it takes Tomcat's ClientAbortException
        IOException timeout = new AsyncRequestNotUsableException("Response not usable", new SocketTimeoutException());
        IOException abort = new AsyncRequestNotUsableException("Response not usable", new IOException("Broken pipe"));

        assertTrue(ApiErrorSupport.isClientDisconnect(abort));
        assertFalse(ApiErrorSupport.isClientDisconnect(timeout));
        assertFalse(ApiErrorSupport.isClientDisconnect(writeJson(answer(5_000), timeout)));
    }

    /** Only an I/O failure can be the client leaving, whatever another exception says or wraps. */
    @Test
    void nonIoFailure_isNotADisconnect() {
        assertFalse(ApiErrorSupport.isClientDisconnect(new IllegalStateException("Broken pipe")));
        assertFalse(ApiErrorSupport.isClientDisconnect(
                new IllegalStateException("could not execute statement", new IOException("Broken pipe"))));
    }

    private static Answer answer(int lines) {
        return new Answer(IntStream.range(0, lines).mapToObj(no -> new Line(no, "line " + no)).toList());
    }

    /** What Spring's JSON converter throws when the connection fails with {@code failure} (null: it does not). */
    private static Exception writeJson(Object body, IOException failure) {
        HttpHeaders headers = new HttpHeaders();
        HttpOutputMessage connection = new HttpOutputMessage() {
            @Override
            public OutputStream getBody() {
                return new OutputStream() {
                    @Override
                    public void write(int b) throws IOException {
                        if (failure != null) {
                            throw failure;
                        }
                    }
                };
            }

            @Override
            public HttpHeaders getHeaders() {
                return headers;
            }
        };
        return assertThrows(Exception.class, () -> new JacksonJsonHttpMessageConverter(JsonMapper.builder().build())
                .write(body, MediaType.APPLICATION_JSON, connection));
    }
}
