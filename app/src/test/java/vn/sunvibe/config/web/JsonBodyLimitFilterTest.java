package vn.sunvibe.config.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.DelegatingServletInputStream;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.ServletInputStream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.shared.logging.CorrelationId;

/**
 * The common limit of request bodies, without a server (auth-email-access hardening spec 4.4, H-6, HS-10): 16 KiB for the
 * account paths, 1 MiB for every other write of the API, and nothing for the routes that say so themselves.
 */
class JsonBodyLimitFilterTest {

    private static final int KIB_16 = 16 * 1024;
    private static final int MIB_1 = 1024 * 1024;
    private static final String LOGIN = "/api/v1/auth/login";
    private static final String ASSIGNMENTS = "/api/v1/staff/owner-leads/assignments";
    private static final String CORRELATION_ID = "01J0000000000000000000TEST";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JsonBodyLimitFilter filter = new JsonBodyLimitFilter(JSON);
    private final AtomicInteger bytesRead = new AtomicInteger();
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final MockFilterChain chain = new MockFilterChain();

    @BeforeEach
    void setUp() {
        MDC.put(CorrelationId.MDC_KEY, CORRELATION_ID);
    }

    @AfterEach
    void tearDown() {
        MDC.remove(CorrelationId.MDC_KEY);
    }

    @ParameterizedTest
    @ValueSource(strings = { LOGIN, "/api/v1/auth/registration/email", "/api/v1/me/password/change",
            "/api/v1/me/brokerage-agreements/confirmations" })
    void accountPath_exactly16KiB_passes(String path) throws Exception {
        filter.doFilter(announced("POST", path, KIB_16), response, chain);
        assertThat(chain.getRequest()).isNotNull();

        MockFilterChain second = new MockFilterChain();
        filter.doFilter(chunked("POST", path, KIB_16), response, second);
        assertThat(second.getRequest().getInputStream().readAllBytes()).hasSize(KIB_16);
    }

    @ParameterizedTest
    @ValueSource(strings = { LOGIN, "/api/v1/auth/registration/email", "/api/v1/me/password/change",
            "/api/v1/me/brokerage-agreements/confirmations" })
    void accountPath_oneByteOverAnnounced_413NothingRead(String path) throws Exception {
        filter.doFilter(announced("POST", path, KIB_16 + 1), response, chain);

        assertTooLarge();
        assertThat(bytesRead).hasValue(0);
    }

    @Test
    void accountPath_oneByteOverWithoutLength_413() throws Exception {
        filter.doFilter(chunked("POST", LOGIN, KIB_16 + 1), response, chain);

        assertTooLarge();
    }

    @ParameterizedTest
    @ValueSource(strings = { "POST", "PUT", "PATCH" })
    void otherPath_exactly1MiB_passes_oneByteOver_413(String method) throws Exception {
        filter.doFilter(announced(method, ASSIGNMENTS, MIB_1), response, chain);
        assertThat(chain.getRequest()).isNotNull();
        MockFilterChain second = new MockFilterChain();
        filter.doFilter(chunked(method, ASSIGNMENTS, MIB_1), response, second);
        assertThat(second.getRequest().getInputStream().readAllBytes()).hasSize(MIB_1);
        bytesRead.set(0);

        MockHttpServletResponse overAnnounced = new MockHttpServletResponse();
        filter.doFilter(announced(method, ASSIGNMENTS, MIB_1 + 1), overAnnounced, new MockFilterChain());
        assertThat(overAnnounced.getStatus()).isEqualTo(413);
        assertThat(bytesRead).hasValue(0);

        MockHttpServletResponse overChunked = new MockHttpServletResponse();
        filter.doFilter(chunked(method, ASSIGNMENTS, MIB_1 + 1), overChunked, new MockFilterChain());
        assertThat(overChunked.getStatus()).isEqualTo(413);
    }

    /** Whatever its size, no more than the limit and one byte is taken from a body without a length. */
    @Test
    void bodyWithoutLength_readStopsAtTheLimit() throws Exception {
        filter.doFilter(chunked("POST", LOGIN, 5 * MIB_1), response, chain);

        assertTooLarge();
        assertThat(bytesRead).hasValue(KIB_16 + 1);
    }

    /** The container stops at an announced length, so such a body goes on unread. */
    @Test
    void bodyWithLength_withinLimit_isNotReadHere() throws Exception {
        MockHttpServletRequest request = announced("POST", LOGIN, 100);

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isSameAs(request);
        assertThat(bytesRead).hasValue(0);
    }

    /** The next filters see the same bytes, by stream or by reader, and still that no length was announced. */
    @Test
    void bodyWithoutLength_goesOnUnchanged() throws Exception {
        byte[] body = "{\"name\":\"Hòa Cường\"}".getBytes(StandardCharsets.UTF_8);

        filter.doFilter(chunked("POST", LOGIN, body), response, chain);
        assertThat(chain.getRequest().getInputStream().readAllBytes()).isEqualTo(body);
        assertThat(chain.getRequest().getInputStream().isFinished()).isTrue();
        assertThat(chain.getRequest().getContentLengthLong()).isEqualTo(-1);

        MockFilterChain second = new MockFilterChain();
        filter.doFilter(chunked("POST", LOGIN, body), response, second);
        assertThat(second.getRequest().getReader().readLine()).isEqualTo("{\"name\":\"Hòa Cường\"}");
    }

    /** The servlet contract: UnsupportedEncodingException, which is answered as a client error. */
    @Test
    void bodyWithoutLength_unknownCharset_readerThrowsUnsupportedEncoding() throws Exception {
        MockHttpServletRequest request = chunked("POST", LOGIN, 2);
        request.setCharacterEncoding("x-unknown-charset");

        filter.doFilter(request, response, chain);

        assertThatThrownBy(() -> chain.getRequest().getReader()).isInstanceOf(UnsupportedEncodingException.class);
    }

    @Test
    void noBody_passes() throws Exception {
        filter.doFilter(chunked("POST", "/api/v1/auth/session/logout", 0), response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(chain.getRequest().getInputStream().read()).isEqualTo(-1);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    /** Matched as Spring MVC matches it: UTF-8 segments and no matrix parameters, whatever charset the request names. */
    @ParameterizedTest
    @ValueSource(strings = { "/api/v1/%61uth/login", "/api/v1/auth;x=1/login" })
    void pathWrittenAnotherWay_hasTheSameLimit(String uri) throws Exception {
        MockHttpServletRequest request = announced("POST", uri, KIB_16 + 1);
        request.setCharacterEncoding("UTF-16");

        filter.doFilter(request, response, chain);

        assertTooLarge();
    }

    /** The photo uploads check their own size, and the report of a listing reads no body. */
    @ParameterizedTest
    @ValueSource(strings = { "/api/v1/staff/survey-media/01JMED1A000000000000000001/content",
            "/api/v1/staff/listings/01JL1ST0000000000000000001/photos/01JPH0T0000000000000000001/content",
            "/api/v1/public/listing-reports" })
    void routeWithItsOwnRule_passesUnread(String path) throws Exception {
        for (String method : List.of("POST", "PUT")) {
            for (MockHttpServletRequest request : List.of(announced(method, path, MIB_1 + 1),
                    chunked(method, path, MIB_1 + 1))) {
                MockFilterChain passed = new MockFilterChain();

                filter.doFilter(request, response, passed);

                assertThat(passed.getRequest()).isSameAs(request);
            }
        }
        assertThat(bytesRead).hasValue(0);
    }

    /** Those routes allow 16 KiB in a filter of their own, for a POST: it sees the request as it came. */
    @ParameterizedTest
    @ValueSource(strings = { "/api/v1/public/owner-intake-requests",
            "/api/v1/staff/listings/01JL1ST0000000000000000001/revisions/1/photos",
            "/api/v1/staff/survey-checklists/01JCHECK000000000000000001/media",
            "/api/v1/staff/survey-checklists/01JCHECK000000000000000001/media/01JMED1A000000000000000001/deselection",
            "/api/v1/staff/survey-media/01JMED1A000000000000000001/removal",
            "/api/v1/staff/survey-media/01JMED1A000000000000000001/hold",
            "/api/v1/staff/survey-media/01JMED1A000000000000000001/hold-release" })
    void routeWithAStricterFilter_postPassesUnread_otherMethodIsBounded(String path) throws Exception {
        for (MockHttpServletRequest request : List.of(announced("POST", path, MIB_1 + 1),
                chunked("POST", path, MIB_1 + 1))) {
            MockFilterChain passed = new MockFilterChain();

            filter.doFilter(request, response, passed);

            assertThat(passed.getRequest()).isSameAs(request);
        }
        assertThat(bytesRead).hasValue(0);

        filter.doFilter(announced("PUT", path, MIB_1 + 1), response, chain);
        assertTooLarge();
    }

    @Test
    void read_isNotFiltered() throws Exception {
        MockHttpServletRequest request = announced("GET", ASSIGNMENTS, 0);

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isSameAs(request);
    }

    private void assertTooLarge() throws Exception {
        assertThat(chain.getRequest()).as("the request must not reach the application").isNull();
        assertThat(response.getStatus()).isEqualTo(413);
        JsonNode body = JSON.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        assertThat(List.copyOf(body.propertyNames())).containsExactly("code", "message", "errors", "correlationId");
        assertThat(body.path("code").asString()).isEqualTo("PAYLOAD_TOO_LARGE");
        assertThat(body.path("message").asString()).isEqualTo("The request is too large.");
        assertThat(body.path("errors").size()).isZero();
        assertThat(body.path("correlationId").asString()).isEqualTo(CORRELATION_ID);
    }

    private MockHttpServletRequest announced(String method, String uri, int length) {
        return request(method, uri, new byte[length], length);
    }

    /** A body sent without a length: the container reports -1. */
    private MockHttpServletRequest chunked(String method, String uri, int length) {
        return chunked(method, uri, new byte[length]);
    }

    private MockHttpServletRequest chunked(String method, String uri, byte[] body) {
        MockHttpServletRequest request = request(method, uri, body, -1);
        request.addHeader("Transfer-Encoding", "chunked");
        return request;
    }

    private MockHttpServletRequest request(String method, String uri, byte[] body, long announcedLength) {
        ServletInputStream counted = new DelegatingServletInputStream(new ByteArrayInputStream(body) {
            @Override
            public synchronized int read() {
                int next = super.read();
                bytesRead.addAndGet(next < 0 ? 0 : 1);
                return next;
            }

            @Override
            public synchronized int read(byte[] buffer, int offset, int length) {
                int read = super.read(buffer, offset, length);
                bytesRead.addAndGet(Math.max(read, 0));
                return read;
            }
        });
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri) {
            @Override
            public ServletInputStream getInputStream() {
                return counted;
            }

            @Override
            public int getContentLength() {
                return (int) announcedLength;
            }

            @Override
            public long getContentLengthLong() {
                return announcedLength;
            }
        };
        request.setContentType("application/json");
        return request;
    }
}
