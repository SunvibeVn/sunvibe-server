package vn.sunvibe.listing.core.presentation.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.NonNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.RequestPath;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import tools.jackson.databind.ObjectMapper;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.presentation.controller.ListingPublicController;
import vn.sunvibe.listing.core.presentation.controller.ListingSitemapController;
import vn.sunvibe.listing.core.presentation.exception.ListingExceptionHandler;
import vn.sunvibe.shared.constant.error.ErrorCode;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * The edge of the anonymous public reads (ADR-012 decision 4): one listing by its code,
 * {@link ListingPublicController#PATH} (listing-publish E06-S7 spec E06S7-D7, D8), the list of shown listings,
 * {@link ListingPublicController#LIST_PATH} (listing-search E07-S13 spec E07S13-D11), and the sitemap feed,
 * {@link ListingSitemapController#PATH} (listing-detail E07-S4 spec E07S4-D12). For a GET or a HEAD of the three paths
 * only, it sets {@code Cache-Control: no-store} before anything else, so every answer of them carries it, whoever
 * writes it later. A HEAD of any of them is answered 405 with {@code Allow: GET} and no body, the switch on or off
 * (SV-338 (1)); an anonymous HEAD never gets here, since the security chain answers it 401 first. While the switch
 * {@code app.listing.public-read.enabled} is off (the default), a GET of any of them, or a GET of a code not of the
 * code's form ({@link ListingCode#isWellFormed}), gets the one 404 written here, the body of a hidden listing. In none of
 * these cases is the chain called: no controller, transaction or connection is reached. The switch is read once, at
 * start-up.
 * <p>
 * Runs after the correlation id filter, the rate limiter (which counts the GETs, so a burst gets its 429) and Spring
 * Security, as {@code OwnerIntakeEnabledFilter} does, so the 404 carries the correlation id and the CORS headers.
 */
@Component
@Order(-1)
public class ListingPublicReadFilter extends OncePerRequestFilter {

    private static final PathPattern PUBLIC_PATH = PathPatternParser.defaultInstance.parse(ListingPublicController.PATH);
    private static final PathPattern LIST_PATH =
            PathPatternParser.defaultInstance.parse(ListingPublicController.LIST_PATH);
    private static final PathPattern SITEMAP_PATH =
            PathPatternParser.defaultInstance.parse(ListingSitemapController.PATH);
    private static final String CODE = "code";

    private final ObjectMapper objectMapper;
    private final boolean enabled;

    public ListingPublicReadFilter(ObjectMapper objectMapper,
                                   @Value("${app.listing.public-read.enabled:false}") boolean enabled) {
        this.objectMapper = objectMapper;
        this.enabled = enabled;
    }

    /** GET and HEAD only, and only the three public paths as MVC and Security match them. */
    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        String method = request.getMethod();
        if (!HttpMethod.GET.matches(method) && !HttpMethod.HEAD.matches(method)) {
            return true;
        }
        PathContainer path = pathOf(request);
        return !PUBLIC_PATH.matches(path) && !LIST_PATH.matches(path) && !SITEMAP_PATH.matches(path);
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        if (HttpMethod.HEAD.matches(request.getMethod())) {
            // E07S13-D11 (SV-338 (1)): a HEAD would otherwise reach the controller and skip the GET rate rule
            response.setStatus(HttpStatus.METHOD_NOT_ALLOWED.value());
            response.setHeader(HttpHeaders.ALLOW, HttpMethod.GET.name());
            return;
        }
        PathContainer path = pathOf(request);
        // the feed's last segment also matches the detail's {code}; it is no code, so it is asked first
        boolean readable = LIST_PATH.matches(path) || SITEMAP_PATH.matches(path)
                || ListingCode.isWellFormed(codeOf(path));
        if (enabled && readable) {
            filterChain.doFilter(request, response);
            return;
        }
        response.setStatus(HttpStatus.NOT_FOUND.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(ErrorResponse.of(ErrorCode.NOT_FOUND,
                ListingExceptionHandler.NOT_FOUND_MESSAGE, List.of())));
    }

    /**
     * Path segments decoded as UTF-8 and matrix parameters dropped, as Spring MVC and Spring Security read them; the
     * request's character encoding comes from the client and is not used.
     */
    private static PathContainer pathOf(HttpServletRequest request) {
        return RequestPath.parse(request.getRequestURI(), request.getContextPath()).pathWithinApplication();
    }

    /** The code as the controller receives it: the decoded value of the matched segment, or null for another path. */
    private static String codeOf(PathContainer path) {
        PathPattern.PathMatchInfo match = PUBLIC_PATH.matchAndExtract(path);
        return match == null ? null : match.getUriVariables().get(CODE);
    }
}
