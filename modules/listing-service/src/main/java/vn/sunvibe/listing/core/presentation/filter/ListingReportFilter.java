package vn.sunvibe.listing.core.presentation.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.NonNull;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.RequestPath;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import vn.sunvibe.listing.core.presentation.controller.ListingReportController;

import java.io.IOException;

/**
 * The edge of the anonymous report path, {@link ListingReportController#PATH} (listing-detail E07-S2 spec E07S2-D11;
 * E07-S3 spec E07S3-D1). For a POST of the path only, it sets {@code Cache-Control: no-store}, so every answer written
 * after it carries the header (ADR-012 decision 4), and always calls the chain: the route reads no body, so no length is
 * refused here. Nothing is read from the body.
 * <p>
 * Runs after the correlation id filter, the rate limiter (so a burst gets its 429 first, without {@code no-store}) and
 * Spring Security, as {@code OwnerIntakeBodyLimitFilter} does.
 */
@Component
@Order(0)
public class ListingReportFilter extends OncePerRequestFilter {

    private static final PathPattern REPORT_PATH = PathPatternParser.defaultInstance.parse(ListingReportController.PATH);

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
        filterChain.doFilter(request, response);
    }
}
