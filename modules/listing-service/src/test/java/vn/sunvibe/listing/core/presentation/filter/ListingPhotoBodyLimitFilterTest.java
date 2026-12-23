package vn.sunvibe.listing.core.presentation.filter;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.listing.core.presentation.exception.PhotoBodyTooLargeException;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The JSON body of the photo create is capped at 16 KiB, before the handler and while it is read (listing-publish
 * E06-S11 spec 4.2 row 2): a larger announced length is answered 413 here, a body without a length fails its read past
 * the limit, and one that is not JSON is answered 415. Other paths and methods are left as they are. The request and
 * response are JDK proxies, as in {@link ListingReportFilterTest}.
 */
class ListingPhotoBodyLimitFilterTest {

    private static final int LIMIT = 16 * 1024;
    private static final String CREATE =
            "/api/v1/staff/listings/01JLISTING0000000000000001/revisions/1/photos";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ListingPhotoBodyLimitFilter filter = new ListingPhotoBodyLimitFilter(JSON);
    private final List<ServletRequest> chained = new ArrayList<>();
    private final FilterChain chain = (request, response) -> chained.add(request);

    @Test
    void filter_overSixteenKib_413BeforeHandler() throws Exception {
        Recorded response = new Recorded();

        filter.doFilter(request("POST", CREATE, "application/json", LIMIT + 1L, new byte[LIMIT + 1]),
                response.proxy(), chain);

        assertEquals(List.of(), chained, "nothing is read or parsed");
        assertEquals(413, response.status);
        JsonNode body = JSON.readTree(response.body.toString());
        assertEquals("PAYLOAD_TOO_LARGE", body.path("code").asString());
        assertEquals("Request body is larger than 16 KiB.", body.path("message").asString());
        assertEquals(0, body.path("errors").size());
        assertEquals("application/json", response.contentType);
    }

    @Test
    void filter_exactlySixteenKib_readInFull() throws Exception {
        byte[] content = new byte[LIMIT];
        content[LIMIT - 1] = 7;
        Recorded response = new Recorded();

        filter.doFilter(request("POST", CREATE, "application/json", LIMIT, content), response.proxy(), chain);

        assertEquals(1, chained.size());
        assertArrayEquals(content, chained.getFirst().getInputStream().readAllBytes());
        assertEquals(0, response.status);
    }

    @Test
    void filter_unlengthedOverSixteenKib_failsWhileRead() throws Exception {
        filter.doFilter(request("POST", CREATE, "application/json", -1, new byte[LIMIT + 1]), new Recorded().proxy(),
                chain);

        InputStream body = chained.getFirst().getInputStream();
        assertThrows(PhotoBodyTooLargeException.class, body::readAllBytes);

        chained.clear();
        filter.doFilter(request("POST", CREATE, "application/json", -1, new byte[LIMIT + 1]), new Recorded().proxy(),
                chain);
        InputStream byByte = chained.getFirst().getInputStream();
        for (int read = 0; read < LIMIT; read++) {
            assertEquals(0, byByte.read());
        }
        assertThrows(PhotoBodyTooLargeException.class, byByte::read);
    }

    @Test
    void filter_unlengthedNonJson_415() throws Exception {
        for (String type : new String[] {"application/x-www-form-urlencoded", "text/plain", "not a type", null}) {
            chained.clear();
            Recorded response = new Recorded();

            filter.doFilter(request("POST", CREATE, type, -1, new byte[10]), response.proxy(), chain);

            assertEquals(List.of(), chained, type);
            assertEquals(415, response.status, type);
            JsonNode body = JSON.readTree(response.body.toString());
            assertEquals("MALFORMED_REQUEST", body.path("code").asString(), type);
            assertEquals("The request cannot be processed.", body.path("message").asString(), type);
            assertEquals("application/json, application/*+json", response.headers.get("Accept"), type);
        }
        for (String type : List.of("application/json", "application/json;charset=UTF-8", "application/ld+json")) {
            chained.clear();
            filter.doFilter(request("POST", CREATE, type, -1, new byte[10]), new Recorded().proxy(), chain);
            assertEquals(1, chained.size(), type);
        }
    }

    @Test
    void filter_otherPaths_untouched() throws Exception {
        String listing = "/api/v1/staff/listings/01JLISTING0000000000000001";
        Map<String, HttpServletRequest> requests = new LinkedHashMap<>();
        requests.put("the read of the path", request("GET", CREATE, null, -1, new byte[0]));
        requests.put("the content upload", request("PUT", listing + "/photos/01JPHOTO000000000000000001/content",
                "application/octet-stream", 1_000_000, new byte[0]));
        requests.put("the removal", request("DELETE", CREATE + "/01JPHOTO000000000000000001", null, -1, new byte[0]));
        requests.put("the submission", request("POST", listing + "/revisions/1/submission", "application/json", 100_000,
                new byte[0]));
        requests.put("below the path", request("POST", CREATE + "/x", "text/plain", 100_000, new byte[0]));
        requests.put("a survey photo", request("POST",
                "/api/v1/staff/survey-checklists/01JCHECK000000000000000001/media", "text/plain", 100_000, new byte[0]));

        for (Map.Entry<String, HttpServletRequest> entry : requests.entrySet()) {
            chained.clear();
            Recorded response = new Recorded();

            filter.doFilter(entry.getValue(), response.proxy(), chain);

            assertEquals(1, chained.size(), entry.getKey());
            assertSame(entry.getValue(), chained.getFirst(), entry.getKey());
            assertEquals(0, response.status, entry.getKey());
        }
    }

    /** The create's path as MVC matches it: segments decoded as UTF-8, matrix parameters dropped (security.md, SV-019). */
    @Test
    void filter_encodedOrMatrixPath_stillLimited() throws Exception {
        for (String path : List.of(CREATE + ";v=1", CREATE.replace("/photos", "/%70hotos"))) {
            chained.clear();
            Recorded response = new Recorded();

            filter.doFilter(request("POST", path, "application/json", LIMIT + 1L, new byte[0]), response.proxy(), chain);

            assertEquals(413, response.status, path);
            assertEquals(List.of(), chained, path);
        }
    }

    /** A request with its announced length, or -1 for none (chunked); any other read fails the test. */
    private static HttpServletRequest request(String method, String uri, String contentType, long contentLength,
                                              byte[] content) {
        Map<String, Object> attributes = new HashMap<>();
        ServletInputStream stream = stream(content);
        return (HttpServletRequest) Proxy.newProxyInstance(ListingPhotoBodyLimitFilterTest.class.getClassLoader(),
                new Class<?>[] {HttpServletRequest.class}, (proxy, call, arguments) -> switch (call.getName()) {
                    case "getMethod" -> method;
                    case "getRequestURI" -> uri;
                    case "getContextPath" -> "";
                    case "getContentType" -> contentType;
                    case "getContentLengthLong" -> contentLength;
                    case "getContentLength" -> (int) contentLength;
                    case "getInputStream" -> stream;
                    case "getHeader" -> "Transfer-Encoding".equals(arguments[0]) && contentLength < 0
                            && content.length > 0 ? "chunked" : null;
                    case "getDispatcherType" -> DispatcherType.REQUEST;
                    case "getAttribute" -> attributes.get((String) arguments[0]);
                    case "setAttribute" -> attributes.put((String) arguments[0], arguments[1]);
                    case "removeAttribute" -> attributes.remove((String) arguments[0]);
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == arguments[0];
                    case "toString" -> method + " " + uri;
                    default -> throw new UnsupportedOperationException(call.getName());
                });
    }

    private static ServletInputStream stream(byte[] content) {
        ByteArrayInputStream bytes = new ByteArrayInputStream(content);
        return new ServletInputStream() {
            @Override
            public int read() {
                return bytes.read();
            }

            @Override
            public int read(byte[] buffer, int offset, int length) {
                return bytes.read(buffer, offset, length);
            }

            @Override
            public boolean isFinished() {
                return bytes.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener readListener) {
                throw new UnsupportedOperationException("setReadListener");
            }
        };
    }

    /** What the filter wrote to its response. */
    private static final class Recorded {

        private final Map<String, String> headers = new LinkedHashMap<>();
        private final StringWriter body = new StringWriter();
        private final PrintWriter writer = new PrintWriter(body);
        private int status;
        private String contentType;

        HttpServletResponse proxy() {
            return (HttpServletResponse) Proxy.newProxyInstance(ListingPhotoBodyLimitFilterTest.class.getClassLoader(),
                    new Class<?>[] {HttpServletResponse.class}, (proxy, call, arguments) -> switch (call.getName()) {
                        case "setHeader" -> headers.put((String) arguments[0], (String) arguments[1]);
                        case "setStatus" -> {
                            status = (int) arguments[0];
                            yield null;
                        }
                        case "setContentType" -> {
                            contentType = (String) arguments[0];
                            yield null;
                        }
                        case "setCharacterEncoding" -> null;
                        case "getWriter" -> writer;
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == arguments[0];
                        case "toString" -> "response";
                        default -> throw new UnsupportedOperationException(call.getName());
                    });
        }
    }
}
