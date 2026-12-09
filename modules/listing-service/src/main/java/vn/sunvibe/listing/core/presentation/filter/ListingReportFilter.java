package vn.sunvibe.listing.core.presentation.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.NonNull;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.RequestPath;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import tools.jackson.databind.ObjectMapper;
import vn.sunvibe.listing.core.presentation.controller.ListingReportController;
import vn.sunvibe.shared.constant.error.ErrorCode;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * The edge of the anonymous report path, {@link ListingReportController#PATH} (listing-detail E07-S2 spec E07S2-D11).
 * For a POST of the path only, it first sets {@code Cache-Control: no-store}, so every answer written after it carries
 * the header (ADR-012 decision 4). It then answers 413 {@code PAYLOAD_TOO_LARGE} itself, without calling the chain, when
 * the announced {@code Content-Length} is above {@value #MAX_BODY_BYTES} bytes or absent: a browser's {@code fetch} of a
 * string body always sends the length, the container reads no more than the length announced, and a body of unknown
 * length is not taken. Nothing is read from the body here.
 * <p>
 * Runs after the correlation id filter, the rate limiter (so a burst gets its 429 first, without {@code no-store}) and
 * Spring Security, as {@code OwnerIntakeBodyLimitFilter} does, so the 413 carries the correlation id and the CORS headers.
 */
@Component
@Order(0)
public class ListingReportFilter extends OncePerRequestFilter {

    /** The largest body taken: 16 KB, as the public intake form's. */
    static final int MAX_BODY_BYTES = 16_384;
    static final String TOO_LARGE_MESSAGE = "Request body is larger than 16 KB.";

    private static final PathPattern REPORT_PATH = PathPatternParser.defaultInstance.parse(ListingReportController.PATH);

    private final ObjectMapper objectMapper;

    public ListingReportFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** POST only, and only the report path as MVC and Security match it (security.md, SV-019). */
    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        if (!HttpMethod.POST.matches(request.getMethod())) {
            return true;
        }
        // Path segments decoded as UTF-8 and matrix parameters dropped; the client's character encoding is not used
        return !REPORT_PATH.matches(RequestPath.parse(request.getRequestURI(), request.getContextPath())
                .pathWithinApplication());
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        long contentLength = request.getContentLengthLong();
        if (contentLength < 0 || contentLength > MAX_BODY_BYTES) {
            response.setStatus(HttpStatus.CONTENT_TOO_LARGE.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write(objectMapper.writeValueAsString(
                    ErrorResponse.of(ErrorCode.PAYLOAD_TOO_LARGE, TOO_LARGE_MESSAGE, List.of())));
            return;
        }
        filterChain.doFilter(request, response);
    }
}
