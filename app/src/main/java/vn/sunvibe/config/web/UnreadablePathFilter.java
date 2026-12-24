package vn.sunvibe.config.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.RequestPath;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.shared.constant.error.ErrorCode;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

/**
 * A request whose path cannot be read answers 400. The container decodes the path without its parameters ({@code
 * ;name=value}); every reader after it, a path filter, Spring Security or Spring MVC, decodes those too. So they are read
 * here once, before the first of them. The message of the failure quotes the path, so it goes nowhere.
 * <p>
 * Runs after {@link CorrelationIdFilter}, whose id the answer carries. The answer is written here, before the rate limit
 * and Spring Security, so it has no CORS headers; no web page of ours sends a path parameter.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 6)
public class UnreadablePathFilter extends OncePerRequestFilter {

    private static final String MESSAGE = "The request could not be read.";

    private final JsonMapper jsonMapper;

    public UnreadablePathFilter(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (isReadable(request)) {
            filterChain.doFilter(request, response);
            return;
        }
        response.setStatus(HttpStatus.BAD_REQUEST.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(jsonMapper.writeValueAsString(
                ErrorResponse.of(ErrorCode.MALFORMED_REQUEST, MESSAGE, List.of())));
    }

    private static boolean isReadable(HttpServletRequest request) {
        try {
            RequestPath.parse(request.getRequestURI(), request.getContextPath());
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
