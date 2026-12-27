package vn.sunvibe.auth.core.infrastructure.security.ratelimit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.RequestPath;
import org.springframework.stereotype.Component;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.DefaultCorsProcessor;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import tools.jackson.databind.ObjectMapper;
import vn.sunvibe.shared.constant.error.ErrorCode;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.shared.logging.CorrelationId;
import vn.sunvibe.shared.time.AppClock;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Answers 429 Too Many Requests when one client IP calls a sensitive endpoint
 * too often (brute-force passwords or OTPs, mass registration, e-mail bombing).
 * <p>
 * Runs before Spring Security so rejected requests cost almost nothing. The IP
 * is the direct peer address: behind a reverse proxy, configure
 * {@code server.forward-headers-strategy} so it is the real client's
 * (trusting {@code X-Forwarded-For} blindly would let clients pick their own key).
 * <p>
 * A rule with a key limit honours the web server's service key (listing-search E07-S13 spec E07S13-D12, D13; ADR-012
 * decision 4), a rate budget and never a credential: a request whose {@value #SERVICE_KEY_HEADER} matches the current
 * or the next configured key, compared in constant time over SHA-256 digests, spends the rule's budget of the IP in
 * {@value #VISITOR_IP_HEADER}, when that is one IP literal, then the key's own budget; without a valid key, or on a rule
 * without a key limit, both headers are ignored and the peer address spends as before. Neither the key nor an IP of
 * these headers is logged or kept; {@code X-Forwarded-For} is never read.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RateLimitFilter extends OncePerRequestFilter {

    static final String MESSAGE = "Too many requests. Please try again later.";
    static final String SERVICE_KEY_HEADER = "X-Sunvibe-Service-Key";
    static final String VISITOR_IP_HEADER = "X-Sunvibe-Visitor-Ip";

    /** Paths under it use the ADR-010 error body and never log the client IP; older paths keep their legacy shape. */
    private static final String VERSIONED_API_PREFIX = "/api/v1/";

    private static final Pattern DUPLICATE_SLASHES = Pattern.compile("/{2,}");
    private static final int IPV6_PREFIX_BYTES = 8;

    /** E07S13-D12: a configured key is 32 to 256 visible ASCII characters. */
    private static final Pattern KEY_FORM = Pattern.compile("^[\\x21-\\x7E]{32,256}$");
    private static final int MAX_KEY_LENGTH = 256;
    private static final String KEY_FORM_REFUSED =
            "app.security.rate-limit.service-keys: a key is 32 to 256 visible ASCII characters";
    /** What an empty key slot is compared with, so both slots are always compared. */
    private static final byte[] NO_KEY = new byte[32];
    /** The key's budget of a rule, a fixed word after the rule's bucket; never the key. */
    private static final String KEY_BUCKET = "|service-key";

    /** E07S13-D13 (plan E07S13-P8): an IPv4 or IPv6 literal is at most 45 characters. */
    private static final int MAX_IP_LENGTH = 45;
    private static final Pattern DOTTED_QUAD = Pattern.compile(
            "^((25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])\\.){3}(25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])$");
    /**
     * An IPv6 literal's characters, starting as {@link InetAddress#getByName} reads a literal (a hex digit or a colon),
     * so a value of this form is parsed and never looked up: no zone id, brackets, port, space or list.
     */
    private static final Pattern IPV6_FORM = Pattern.compile("^[0-9A-Fa-f:][0-9A-Fa-f:.]*$");

    private final RateLimitProperties properties;
    private final List<MatchedRule> rules;
    private final TokenBucketRateLimiter rateLimiter;
    private final ObjectMapper objectMapper;
    private final CorsConfigurationSource corsConfigurationSource;
    /** The SHA-256 digests of the configured keys; null for an empty slot. */
    private final byte[] currentKeyDigest;
    private final byte[] nextKeyDigest;

    /**
     * Written by hand: Spring MVC also publishes a CorsConfigurationSource bean, so ours is named explicitly. A
     * configured service key not of its form stops the start-up (E07S13-D12); the message names no key.
     */
    public RateLimitFilter(RateLimitProperties properties, TokenBucketRateLimiter rateLimiter, ObjectMapper objectMapper,
                           @Qualifier("corsConfigurationSource") CorsConfigurationSource corsConfigurationSource) {
        this.properties = properties;
        this.rules = properties.rules().stream()
                .map(rule -> new MatchedRule(rule, PathPatternParser.defaultInstance.parse(rule.path())))
                .toList();
        this.rateLimiter = rateLimiter;
        this.objectMapper = objectMapper;
        this.corsConfigurationSource = corsConfigurationSource;
        this.currentKeyDigest = configuredDigest(properties.serviceKeys().current());
        this.nextKeyDigest = configuredDigest(properties.serviceKeys().next());
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        return !properties.enabled() || matchingRule(request).isEmpty();
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        RateLimitProperties.Rule rule = matchingRule(request).orElseThrow();
        String clientIp = request.getRemoteAddr();
        Spent spent = spend(rule, request, clientIp, AppClock.currentUTC());
        long retryAfterSeconds = spent.retryAfterSeconds();

        if (retryAfterSeconds == 0) {
            filterChain.doFilter(request, response);
            return;
        }

        boolean versionedApi = rule.path().startsWith(VERSIONED_API_PREFIX);
        if (rule.keyed()) {
            // E07S13-D13: the budget's word only, never the key, the visitor's IP or the remote address
            log.warn("Rate limit exceeded: {} {} budget={} [{}]", rule.method(), rule.path(), spent.budget(),
                    CorrelationId.current());
        } else if (versionedApi) {
            log.warn("Rate limit exceeded: {} {} [{}]", rule.method(), rule.path(), CorrelationId.current());
        } else {
            log.warn("Rate limit exceeded: {} {} from {}", rule.method(), rule.path(), clientIp);
        }
        if (versionedApi) {
            // This filter answers before Spring Security's CORS filter, so the browser would not see the 429 otherwise.
            applyCorsHeaders(request, response);
        }
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(versionedApi ? versionedBody() : legacyBody());
    }

    /**
     * Spends the budgets of one request. A keyed rule with a valid service key spends the visitor's budget of the rule,
     * when the request names one visitor IP, and then, only if that passed, the key's own budget (E07S13-D13); any other
     * request spends the remote address's budget of the rule.
     */
    private Spent spend(RateLimitProperties.Rule rule, HttpServletRequest request, String clientIp, Instant now) {
        if (rule.keyed() && validServiceKey(request.getHeader(SERVICE_KEY_HEADER))) {
            String visitorIp = visitorIp(request.getHeader(VISITOR_IP_HEADER));
            if (visitorIp != null) {
                long visitorWait = rateLimiter.tryConsume(rule.bucketKey() + "|" + rateKey(visitorIp), rule.limit(),
                        rule.window(), now);
                if (visitorWait != 0) {
                    return new Spent(visitorWait, "visitor");
                }
            }
            return new Spent(rateLimiter.tryConsume(rule.bucketKey() + KEY_BUCKET, rule.keyLimit(), rule.window(), now),
                    "key");
        }
        return new Spent(rateLimiter.tryConsume(rule.bucketKey() + "|" + rateKey(clientIp), rule.limit(), rule.window(),
                now), "address");
    }

    /**
     * True when the presented key is the current or the next configured one (E07S13-D12). Both slots are compared every
     * time, in constant time over SHA-256 digests (an empty slot against a zero digest, counting false), so the answer's
     * time says neither which slot matched nor how much of a key did. A value longer than a key can be is refused before
     * it is hashed.
     */
    private boolean validServiceKey(String presented) {
        if (presented == null || presented.length() > MAX_KEY_LENGTH) {
            return false;
        }
        byte[] digest = sha256(presented);
        boolean current = MessageDigest.isEqual(digest, currentKeyDigest != null ? currentKeyDigest : NO_KEY)
                & currentKeyDigest != null;
        boolean next = MessageDigest.isEqual(digest, nextKeyDigest != null ? nextKeyDigest : NO_KEY)
                & nextKeyDigest != null;
        return current | next;
    }

    /**
     * The visitor's IP when the header holds one IP literal, else null (plan E07S13-P8 on Java 21, which has no
     * {@code InetAddress.ofLiteral}): at most 45 characters, and either a dotted quad or a value with a colon made only of
     * hex digits, colons and dots that parses as an IPv6 literal. Its first character is a hex digit or a colon, so
     * {@link InetAddress#getByName} parses it and never looks a name up. A zone id, brackets, a port, a space or a list
     * is not this form.
     */
    private static String visitorIp(String header) {
        if (header == null || header.length() > MAX_IP_LENGTH) {
            return null;
        }
        if (DOTTED_QUAD.matcher(header).matches()) {
            return header;
        }
        if (header.indexOf(':') < 0 || !IPV6_FORM.matcher(header).matches()) {
            return null;
        }
        try {
            InetAddress.getByName(header);
            return header;
        } catch (UnknownHostException e) {
            return null;
        }
    }

    /** A configured key's digest, or null for no key; a key not of its form stops the start-up, naming no key. */
    private static byte[] configuredDigest(String key) {
        if (key == null || key.isBlank()) {
            return null;
        }
        if (!KEY_FORM.matcher(key).matches()) {
            throw new IllegalStateException(KEY_FORM_REFUSED);
        }
        return sha256(key);
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /**
     * One IPv6 client holds a whole /64, so the prefix is the client: rotating inside it passes no limit
     * (auth-email-access 5.1). An IPv4 address written as IPv6 is that IPv4 address. Only a literal is parsed: a value with
     * a colon never reaches a name lookup.
     */
    private static String rateKey(String remoteAddr) {
        if (remoteAddr == null || remoteAddr.indexOf(':') < 0) {
            return remoteAddr;
        }
        try {
            InetAddress address = InetAddress.getByName(remoteAddr);
            return address instanceof Inet6Address
                    ? HexFormat.of().formatHex(address.getAddress(), 0, IPV6_PREFIX_BYTES) + "/64"
                    : address.getHostAddress();
        } catch (UnknownHostException e) {
            return remoteAddr;
        }
    }

    private String legacyBody() {
        return "{\"code\":%d,\"message\":\"%s\",\"errorTime\":\"%s\"}"
                .formatted(HttpStatus.TOO_MANY_REQUESTS.value(), MESSAGE, AppClock.currentUTC());
    }

    private String versionedBody() {
        return objectMapper.writeValueAsString(ErrorResponse.of(ErrorCode.RATE_LIMITED, MESSAGE, List.of()));
    }

    /** Only an allowed origin gets the headers; a disallowed one must not be answered 403 by the CORS processor. */
    private void applyCorsHeaders(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        CorsConfiguration corsConfiguration = corsConfigurationSource.getCorsConfiguration(request);
        if (origin == null || corsConfiguration == null || corsConfiguration.checkOrigin(origin) == null) {
            return;
        }
        new DefaultCorsProcessor().processRequest(corsConfiguration, request, response);
    }

    /**
     * Matches the way Spring MVC and Spring Security route: a {@link PathPattern} on the
     * parsed path, with segments decoded as UTF-8 and {@code ;...} parameters dropped.
     * Matching the raw URI would let {@code /api/v1/auth/log%69n} skip the limit, and the
     * request's character encoding comes from the client, so it is never used.
     * Duplicate slashes are merged first, so {@code /api//auth/login} is counted too
     * (the firewall refuses it anyway; counting more is the safe side).
     * <p>
     * A HEAD is counted by the rule of the GET, in the same bucket: unless something refuses it first, Spring MVC answers
     * it with the handler of the GET.
     * Every other method needs a rule of its own, so OPTIONS stays free.
     */
    private Optional<RateLimitProperties.Rule> matchingRule(HttpServletRequest request) {
        RequestPath path = RequestPath.parse(DUPLICATE_SLASHES.matcher(request.getRequestURI()).replaceAll("/"),
                request.getContextPath());
        return rules.stream()
                .filter(matched -> countsFor(matched.rule(), request.getMethod())
                        && matched.pattern().matches(path.pathWithinApplication()))
                .map(MatchedRule::rule)
                .findFirst();
    }

    private static boolean countsFor(RateLimitProperties.Rule rule, String method) {
        return rule.method().equalsIgnoreCase(method)
                || (HttpMethod.HEAD.matches(method) && HttpMethod.GET.name().equalsIgnoreCase(rule.method()));
    }

    private record MatchedRule(RateLimitProperties.Rule rule, PathPattern pattern) {
    }

    /** What one request spent: zero or the seconds to wait, and the word of the budget that answered. */
    private record Spent(long retryAfterSeconds, String budget) {
    }
}
