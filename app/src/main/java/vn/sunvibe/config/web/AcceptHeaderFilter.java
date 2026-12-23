package vn.sunvibe.config.web;

import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

/**
 * What the application reads of an {@code Accept} header: of each entry the type, the character set by its registered
 * name and the quality. No operation has a form with another parameter, and Spring would copy one into the
 * {@code Content-Type} of the answer. A header that cannot be read becomes a fixed text that cannot be read either: an
 * operation answers it 406, and whatever does not ask for the header answers as before.
 * <p>
 * Runs before Spring Security, whose path rules look for the operation too.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 7)
public class AcceptHeaderFilter extends OncePerRequestFilter {

    private static final String UNREADABLE = "unreadable";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        List<String> values = Collections.list(request.getHeaders(HttpHeaders.ACCEPT));
        filterChain.doFilter(values.isEmpty() ? request : new WithAccept(request, read(values)), response);
    }

    /** The container's error dispatch starts from its own request again, and looks for an operation too. */
    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    private static String read(List<String> values) {
        try {
            return MediaType.parseMediaTypes(values).stream().map(AcceptHeaderFilter::entry)
                    .collect(Collectors.joining(","));
        } catch (IllegalArgumentException e) {
            // Not only of the parser: a quality or a character set is looked at when it is asked for
            return UNREADABLE;
        }
    }

    private static String entry(MediaType type) {
        String charset = type.getCharset() == null ? "" : ";charset=" + type.getCharset().name();
        String quality = type.getQualityValue() == 1 ? "" : ";q=" + type.getQualityValue();
        return type.getType() + "/" + type.getSubtype() + charset + quality;
    }

    private static final class WithAccept extends HttpServletRequestWrapper {

        private final String accept;

        private WithAccept(HttpServletRequest request, String accept) {
            super(request);
            this.accept = accept;
        }

        @Override
        public String getHeader(String name) {
            return HttpHeaders.ACCEPT.equalsIgnoreCase(name) ? accept : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            return HttpHeaders.ACCEPT.equalsIgnoreCase(name) ? Collections.enumeration(List.of(accept))
                    : super.getHeaders(name);
        }
    }
}
