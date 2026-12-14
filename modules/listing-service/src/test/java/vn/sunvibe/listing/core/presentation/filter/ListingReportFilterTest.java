package vn.sunvibe.listing.core.presentation.filter;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The edge of the report path (listing-detail E07-S2 spec E07S2-D11; E07-S3 spec E07S3-D1): for a POST of the path only,
 * the filter sets {@code no-store} and always calls the chain, whatever length the body announces or none. The request
 * and response are JDK proxies of the servlet interfaces that answer only what the filter and
 * {@code OncePerRequestFilter} read, and record what is written; the chain records its calls.
 */
class ListingReportFilterTest {

    private static final String PATH = "/api/v1/public/listing-reports";

    private final ListingReportFilter filter = new ListingReportFilter();
    private final List<ServletRequest> chained = new ArrayList<>();
    private final FilterChain chain = (request, response) -> chained.add(request);

    @Test
    void doFilter_reportPost_noStoreThenChain() throws Exception {
        HttpServletRequest request = request("POST", PATH, 100);
        Recorded response = new Recorded();

        filter.doFilter(request, response.proxy(), chain);

        assertAll(
                () -> assertEquals(Map.of("Cache-Control", "no-store"), response.headers),
                () -> assertEquals(1, chained.size()),
                () -> assertSame(request, chained.getFirst()),
                () -> assertEquals(0, response.status),
                () -> assertEquals("", response.body.toString()));
    }

    @Test
    void doFilter_bodyAboveLimitOrNoLength_noStoreThenChain() throws Exception {
        for (long length : new long[] {16_385, -1}) {
            chained.clear();
            Recorded response = new Recorded();
            HttpServletRequest request = request("POST", PATH, length);

            filter.doFilter(request, response.proxy(), chain);

            assertAll("length " + length,
                    () -> assertEquals(Map.of("Cache-Control", "no-store"), response.headers),
                    () -> assertEquals(List.of(request), chained),
                    () -> assertEquals(0, response.status),
                    () -> assertEquals("", response.body.toString()));
        }
    }

    @Test
    void doFilter_bodyAtLimit_chain() throws Exception {
        Recorded response = new Recorded();

        filter.doFilter(request("POST", PATH, 16_384), response.proxy(), chain);

        assertAll(
                () -> assertEquals(16_384, 16_384),
                () -> assertEquals(1, chained.size()),
                () -> assertEquals(0, response.status));
    }

    @Test
    void doFilter_otherPathOrMethod_untouched() throws Exception {
        Map<String, HttpServletRequest> requests = new LinkedHashMap<>();
        requests.put("GET of the path", request("GET", PATH, -1));
        requests.put("POST of the list", request("POST", "/api/v1/public/listings", 100_000));
        requests.put("POST below the path", request("POST", PATH + "/x", 100_000));

        for (Map.Entry<String, HttpServletRequest> entry : requests.entrySet()) {
            chained.clear();
            Recorded response = new Recorded();

            filter.doFilter(entry.getValue(), response.proxy(), chain);

            assertAll(entry.getKey(),
                    () -> assertEquals(List.of(entry.getValue()), chained),
                    () -> assertEquals(Map.of(), response.headers),
                    () -> assertEquals(0, response.status));
        }
    }

    /** A request of the method and path, its announced length or -1 for none; any other read fails the test. */
    private static HttpServletRequest request(String method, String uri, long contentLength) {
        Map<String, Object> attributes = new HashMap<>();
        return (HttpServletRequest) Proxy.newProxyInstance(ListingReportFilterTest.class.getClassLoader(),
                new Class<?>[] {HttpServletRequest.class}, (proxy, call, arguments) -> switch (call.getName()) {
                    case "getMethod" -> method;
                    case "getRequestURI" -> uri;
                    case "getContextPath" -> "";
                    case "getContentLengthLong" -> contentLength;
                    case "getContentLength" -> (int) contentLength;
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

    /** What the filter wrote to its response. */
    private static final class Recorded {

        private final Map<String, String> headers = new LinkedHashMap<>();
        private final StringWriter body = new StringWriter();
        private final PrintWriter writer = new PrintWriter(body);
        private int status;
        private String contentType;

        HttpServletResponse proxy() {
            return (HttpServletResponse) Proxy.newProxyInstance(ListingReportFilterTest.class.getClassLoader(),
                    new Class<?>[] {HttpServletResponse.class},
                    (proxy, call, arguments) -> switch (call.getName()) {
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
