package vn.sunvibe.config.web;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UnsupportedEncodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;

import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.RequestPath;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.acquisition.core.presentation.controller.OwnerIntakeController;
import vn.sunvibe.listing.core.presentation.controller.ListingController;
import vn.sunvibe.listing.core.presentation.controller.ListingPhotoController;
import vn.sunvibe.listing.core.presentation.controller.ListingReportController;
import vn.sunvibe.shared.constant.error.ErrorCode;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.shared.web.MediaContentPaths;
import vn.sunvibe.survey.core.presentation.controller.media.SurveyMediaController;

/**
 * Bounds the body of a POST, PUT or PATCH of the API before it is parsed (auth-email-access hardening spec 4.4, H-6;
 * SV-053): 16 KiB for the account paths, 1 MiB for the others. A route with a rule of its own is left to it. Above the
 * limit the answer is 413, written here. A larger announced {@code Content-Length} is refused before anything is read; one
 * within the limit goes on unread, since the container stops at it. A body without a length (chunked) is read here, up to
 * the limit and one byte, and handed on from memory.
 * <p>
 * Runs after Spring Security, so a call without a token gets its 401 first and the 413 carries the correlation id and the
 * CORS headers, and after the switch that closes a route it bounds ({@code IntakeEnabledFilter}), so a closed route reads
 * nothing.
 */
@Component
@Order(-1)
public class JsonBodyLimitFilter extends OncePerRequestFilter {

    private static final int ACCOUNT_LIMIT = 16 * 1024;
    private static final int LIMIT = 1024 * 1024;
    private static final String MESSAGE = "The request is too large.";

    private static final Set<String> METHODS = Set.of("POST", "PUT", "PATCH");
    private static final PathPattern API = pattern("/api/v1/**");
    private static final List<PathPattern> ACCOUNT = List.of(pattern("/api/v1/auth/**"), pattern("/api/v1/me/**"));
    /**
     * The two photo uploads check the size of their file themselves. The report of a listing reads no body and answers
     * every request alike (listing-detail E07-S3 spec E07S3-D1).
     */
    private static final List<PathPattern> OWN_RULE = List.of(pattern(MediaContentPaths.UPLOAD_PATTERN),
            pattern(ListingController.PATH + "/*/photos/*/content"), pattern(ListingReportController.PATH));
    /**
     * The POST routes with a filter of their own, which allows 16 KiB of JSON and nothing else: {@code
     * OwnerIntakeBodyLimitFilter}, {@code MediaJsonBodyLimitFilter} and {@code ListingPhotoBodyLimitFilter}.
     */
    private static final List<PathPattern> STRICTER_POST = List.of(pattern(OwnerIntakeController.PATH),
            pattern(ListingPhotoController.PATH), pattern(SurveyMediaController.STAFF + SurveyMediaController.CREATE),
            pattern(SurveyMediaController.STAFF + SurveyMediaController.DESELECTION),
            pattern(SurveyMediaController.STAFF + SurveyMediaController.REMOVAL),
            pattern(SurveyMediaController.STAFF + SurveyMediaController.HOLD),
            pattern(SurveyMediaController.STAFF + SurveyMediaController.HOLD_RELEASE));

    private final JsonMapper jsonMapper;

    public JsonBodyLimitFilter(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    /**
     * The most bytes the body of such a request may have; empty when this limit does not hold for it. Matched the way
     * Spring MVC and Spring Security match: path segments decoded as UTF-8, matrix parameters dropped.
     */
    public static OptionalInt limitOf(String method, PathContainer path) {
        if (!METHODS.contains(method) || !API.matches(path) || matches(OWN_RULE, path)
                || (method.equals("POST") && matches(STRICTER_POST, path))) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(matches(ACCOUNT, path) ? ACCOUNT_LIMIT : LIMIT);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        OptionalInt limit = limitOf(request.getMethod(),
                RequestPath.parse(request.getRequestURI(), request.getContextPath()).pathWithinApplication());
        long announced = request.getContentLengthLong();
        if (limit.isEmpty() || (announced >= 0 && announced <= limit.getAsInt())) {
            filterChain.doFilter(request, response);
            return;
        }
        if (announced > limit.getAsInt()) {
            refuse(response);
            return;
        }
        byte[] body = request.getInputStream().readNBytes(limit.getAsInt() + 1);
        if (body.length > limit.getAsInt()) {
            refuse(response);
            return;
        }
        filterChain.doFilter(new ReadBodyRequest(request, body), response);
    }

    private void refuse(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.CONTENT_TOO_LARGE.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(jsonMapper.writeValueAsString(
                ErrorResponse.of(ErrorCode.PAYLOAD_TOO_LARGE, MESSAGE, List.of())));
    }

    private static PathPattern pattern(String pattern) {
        return PathPatternParser.defaultInstance.parse(pattern);
    }

    private static boolean matches(List<PathPattern> patterns, PathContainer path) {
        return patterns.stream().anyMatch(pattern -> pattern.matches(path));
    }

    /** The same request, its body served from memory. It still announces no length. */
    private static final class ReadBodyRequest extends HttpServletRequestWrapper {

        private final ServletInputStream body;

        ReadBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = new ReadBodyStream(body);
        }

        @Override
        public ServletInputStream getInputStream() {
            return body;
        }

        /** An unknown charset is {@link UnsupportedEncodingException}, as the servlet contract says, not a 500. */
        @Override
        public BufferedReader getReader() throws IOException {
            String encoding = getCharacterEncoding();
            Charset charset;
            try {
                charset = encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
            } catch (IllegalArgumentException e) {
                // The name came from the client, so it is not repeated
                throw new UnsupportedEncodingException("The request character encoding is not supported.");
            }
            return new BufferedReader(new InputStreamReader(body, charset));
        }
    }

    private static final class ReadBodyStream extends ServletInputStream {

        private final ByteArrayInputStream body;

        ReadBodyStream(byte[] body) {
            this.body = new ByteArrayInputStream(body);
        }

        @Override
        public int read() {
            return body.read();
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            return body.read(buffer, offset, length);
        }

        @Override
        public boolean isFinished() {
            return body.available() == 0;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener readListener) {
            throw new IllegalStateException("No request of this API is read asynchronously.");
        }
    }
}
