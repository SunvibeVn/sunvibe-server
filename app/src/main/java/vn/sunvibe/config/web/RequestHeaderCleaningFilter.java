package vn.sunvibe.config.web;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;

/**
 * Cleans a header value before anything reads it: each control character but the tab becomes {@link #REPLACEMENT}. Such
 * a character needs no bad intent, because the server reads one character per byte and Vietnamese text in UTF-8 has
 * bytes in the control range. The request is handled, not refused.
 * <p>
 * A cleaned value never equals a value a client can send: the replacement is outside the one-byte characters a header is
 * read in. So cleaning turns no refused token, key or origin into an accepted one; a printable replacement could.
 * <p>
 * An answer can repeat a request value in a header of its own (CORS repeats the headers a preflight asks for), and the
 * server cannot write the replacement there. There a question mark takes its place, since nothing compares an answer's
 * header with a credential.
 * <p>
 * Runs after {@link CorrelationIdFilter}, which checks its own header against a fixed form, and before the rate limit and
 * Spring Security. A request without such a character, the usual one, passes with its response as the same
 * objects. Cookies, the remote address and the body are the container's and are not touched, and {@code getIntHeader} and
 * {@code getDateHeader} still parse the container's value.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
public class RequestHeaderCleaningFilter extends OncePerRequestFilter {

    /** The Unicode replacement character. */
    static final char REPLACEMENT = '\uFFFD';

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (needsCleaning(request)) {
            chain.doFilter(new CleanedHeadersRequest(request), new RepeatedValuesResponse(response));
        } else {
            chain.doFilter(request, response);
        }
    }

    /** The container's error dispatch starts from its own request again, not from the cleaned one. */
    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    private static boolean needsCleaning(HttpServletRequest request) {
        Enumeration<String> names = request.getHeaderNames();
        while (names != null && names.hasMoreElements()) {
            Enumeration<String> values = request.getHeaders(names.nextElement());
            while (values.hasMoreElements()) {
                if (firstUnsafe(values.nextElement()) >= 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private static int firstUnsafe(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (isUnsafe(value.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isUnsafe(char character) {
        return Character.isISOControl(character) && character != '\t';
    }

    private static String clean(String value) {
        if (value == null || firstUnsafe(value) < 0) {
            return value;
        }
        StringBuilder cleaned = new StringBuilder(value);
        for (int i = 0; i < cleaned.length(); i++) {
            if (isUnsafe(cleaned.charAt(i))) {
                cleaned.setCharAt(i, REPLACEMENT);
            }
        }
        return cleaned.toString();
    }

    private static final class CleanedHeadersRequest extends HttpServletRequestWrapper {

        private CleanedHeadersRequest(HttpServletRequest request) {
            super(request);
        }

        @Override
        public String getHeader(String name) {
            return clean(super.getHeader(name));
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            List<String> values = new ArrayList<>();
            super.getHeaders(name).asIterator().forEachRemaining(value -> values.add(clean(value)));
            return Collections.enumeration(values);
        }

        @Override
        public String getContentType() {
            return clean(super.getContentType());
        }
    }

    private static final class RepeatedValuesResponse extends HttpServletResponseWrapper {

        private RepeatedValuesResponse(HttpServletResponse response) {
            super(response);
        }

        @Override
        public void setHeader(String name, String value) {
            super.setHeader(name, writable(value));
        }

        @Override
        public void addHeader(String name, String value) {
            super.addHeader(name, writable(value));
        }

        @Override
        public void setContentType(String type) {
            super.setContentType(writable(type));
        }

        private static String writable(String value) {
            return value == null ? null : value.replace(REPLACEMENT, '?');
        }
    }
}
