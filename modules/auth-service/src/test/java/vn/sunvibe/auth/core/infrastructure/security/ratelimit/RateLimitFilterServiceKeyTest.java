package vn.sunvibe.auth.core.infrastructure.security.ratelimit;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.shared.logging.CorrelationId;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The service key and the visitor's budget of a keyed rule (listing-search E07-S13 spec E07S13-D12, D13; criteria
 * AC-11, AC-13; Review Focus 2). A valid key with a visitor IP spends that visitor's budget of the rule, then the key's
 * budget; a valid key without an IP spends the key's budget only; no key, a wrong or over-long key, or an unkeyed rule
 * spends the remote address's budget as before. {@code X-Forwarded-For} is never read, and no log line holds the key or
 * an IP. The key form is checked when the filter is built from bound properties. Built by hand as
 * {@code RateLimitFilterTest} builds its filter; the key's own budget is held here with a key limit of 2 (plan
 * E07S13-P7).
 */
class RateLimitFilterServiceKeyTest {

    private static final String LIST_PATH = "/api/v1/public/listings";
    private static final String DETAIL_PATH = "/api/v1/public/listings/TD-2345-6789";
    private static final String KEY_HEADER = "X-Sunvibe-Service-Key";
    private static final String IP_HEADER = "X-Sunvibe-Visitor-Ip";
    private static final String CURRENT = "c".repeat(40);
    private static final String NEXT = "n".repeat(40);
    private static final String REMOTE = "198.51.100.9";
    private static final String VISITOR = "203.0.113.10";
    private static final String OTHER_VISITOR = "203.0.113.11";
    private static final String ALLOWED_ORIGIN = "https://app.example";
    private static final String CORRELATION_ID = "corr-00000001";

    private static final RateLimitProperties.Rule DETAIL = new RateLimitProperties.Rule("GET",
            "/api/v1/public/listings/*", 3, Duration.ofMinutes(1), "public-listing-read");

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger filterLogger = (Logger) LoggerFactory.getLogger(RateLimitFilter.class);

    @BeforeEach
    void captureLogs() {
        logs.start();
        filterLogger.addAppender(logs);
        filterLogger.setLevel(Level.WARN);
        MDC.put(CorrelationId.MDC_KEY, CORRELATION_ID);
    }

    @AfterEach
    void releaseLogs() {
        filterLogger.detachAppender(logs);
        logs.stop();
        MDC.remove(CorrelationId.MDC_KEY);
    }

    @Test
    void doFilter_validKeyAndVisitorIp_spendsVisitorThenKeyBudgets() throws Exception {
        RateLimitFilter filter = filter(2);

        assertEquals(200, get(filter, LIST_PATH, CURRENT, VISITOR));
        assertEquals(200, get(filter, LIST_PATH, CURRENT, VISITOR));
        assertEquals(429, get(filter, LIST_PATH, CURRENT, VISITOR), "the key's 2 spent");
        assertEquals(200, get(filter, LIST_PATH, null, OTHER_VISITOR), "the address budget untouched");

        RateLimitFilter roomyKey = filter(10);
        for (int i = 0; i < 3; i++) {
            assertEquals(200, get(roomyKey, LIST_PATH, CURRENT, VISITOR), "try " + i);
        }
        assertEquals(429, get(roomyKey, LIST_PATH, CURRENT, VISITOR), "the visitor's 3 spent");
        assertEquals(200, get(roomyKey, LIST_PATH, CURRENT, OTHER_VISITOR), "another visitor's budget");
    }

    @Test
    void doFilter_headWithValidKey_spendsTheBudgetsOfTheGet() throws Exception {
        RateLimitFilter filter = filter(4);
        for (int i = 0; i < 3; i++) {
            assertEquals(200, send(filter, "HEAD", LIST_PATH, CURRENT, VISITOR, null), "try " + i);
        }

        assertEquals(429, get(filter, LIST_PATH, CURRENT, VISITOR), "the visitor's 3 spent");
        assertEquals(200, get(filter, LIST_PATH, CURRENT, OTHER_VISITOR), "the key's fourth");
        assertEquals(429, send(filter, "HEAD", LIST_PATH, CURRENT, null, null), "the key's 4 spent");
        assertEquals(200, send(filter, "HEAD", LIST_PATH, null, null, null), "the address budget untouched");
    }

    @Test
    void doFilter_validKeyNoVisitorIp_spendsOnlyTheKeyBudget() throws Exception {
        RateLimitFilter filter = filter(2);

        assertEquals(200, get(filter, LIST_PATH, CURRENT, null));
        assertEquals(200, get(filter, LIST_PATH, CURRENT, null));
        assertEquals(429, get(filter, LIST_PATH, CURRENT, null), "the key's 2 spent");
        assertEquals(429, get(filter, LIST_PATH, CURRENT, VISITOR), "the key's budget serves every visitor");
        for (int i = 0; i < 3; i++) {
            assertEquals(200, get(filter, LIST_PATH, null, null), "the address budget untouched, try " + i);
        }
    }

    @Test
    void doFilter_nextKey_honouredAsTheCurrent() throws Exception {
        RateLimitFilter filter = filter(2);

        assertEquals(200, get(filter, LIST_PATH, NEXT, null));
        assertEquals(200, get(filter, LIST_PATH, CURRENT, null));
        assertEquals(429, get(filter, LIST_PATH, NEXT, null), "one key budget for both values");
        assertEquals(200, get(filter, LIST_PATH, null, null), "the address budget untouched");
    }

    @Test
    void doFilter_invalidOrOverlongKey_spendsTheAddressBudget() throws Exception {
        for (String presented : List.of("w".repeat(40), "c".repeat(257), CURRENT + "c", "")) {
            RateLimitFilter filter = filter(10);
            for (int i = 0; i < 3; i++) {
                assertEquals(200, get(filter, LIST_PATH, presented, VISITOR), presented.length() + " try " + i);
            }

            assertEquals(429, get(filter, LIST_PATH, presented, OTHER_VISITOR),
                    presented.length() + ": the address's 3 spent, the IP header ignored");
            assertEquals(429, get(filter, LIST_PATH, null, null), presented.length() + ": the same address budget");
        }
    }

    @Test
    void doFilter_malformedVisitorIp_countsAsAbsent() throws Exception {
        String overlong = "00000:0000:0000:0000:0000:ffff:255.255.255.255";
        assertEquals(46, overlong.length());
        for (String ip : List.of("203.0.113.300", "example.com", "1.2.3.4, 5.6.7.8", overlong, "fe80::1%eth0", "[::1]",
                "203.0.113.10:8080", " 203.0.113.10", "localhost")) {
            RateLimitFilter filter = filter(4);
            for (int i = 0; i < 4; i++) {
                assertEquals(200, get(filter, LIST_PATH, CURRENT, ip), ip + " try " + i + ": no visitor budget of 3");
            }

            assertEquals(429, get(filter, LIST_PATH, CURRENT, ip), ip + ": the key's 4 spent");
            assertEquals(200, get(filter, LIST_PATH, null, null), ip + ": the address budget untouched");
        }
    }

    @Test
    void doFilter_wellFormedVisitorIp_isTheVisitor() throws Exception {
        for (String ip : List.of("0.0.0.0", "255.255.255.255", "2001:db8::1", "::ffff:203.0.113.10",
                "0000:0000:0000:0000:0000:ffff:255.255.255.255")) {
            RateLimitFilter filter = filter(10);
            for (int i = 0; i < 3; i++) {
                assertEquals(200, get(filter, LIST_PATH, CURRENT, ip), ip + " try " + i);
            }

            assertEquals(429, get(filter, LIST_PATH, CURRENT, ip), ip + ": the visitor's 3 spent");
        }
    }

    @Test
    void doFilter_keyOnUnkeyedRule_spendsTheAddressBudget() throws Exception {
        RateLimitFilter filter = filter(10);
        for (int i = 0; i < 3; i++) {
            assertEquals(200, get(filter, DETAIL_PATH, CURRENT, VISITOR), "try " + i);
        }

        assertEquals(429, get(filter, DETAIL_PATH, CURRENT, OTHER_VISITOR), "the address's 3 spent");
        assertEquals(429, get(filter, DETAIL_PATH, null, null), "the same address budget");
    }

    @Test
    void doFilter_forwardedFor_neverRead() throws Exception {
        RateLimitFilter filter = filter(10);
        for (int i = 0; i < 3; i++) {
            assertEquals(200, send(filter, LIST_PATH, null, null, "192.0.2." + i), "try " + i);
        }

        assertEquals(429, send(filter, LIST_PATH, null, null, "192.0.2.99"));
        assertEquals(429, send(filter, LIST_PATH, CURRENT + "x", VISITOR, "192.0.2.98"));
    }

    @Test
    void doFilter_noKeysConfigured_keyHeaderIgnored() throws Exception {
        for (RateLimitProperties.ServiceKeys none : List.of(new RateLimitProperties.ServiceKeys(null, null),
                new RateLimitProperties.ServiceKeys("", " "))) {
            RateLimitFilter filter = filter(10, none);
            for (int i = 0; i < 3; i++) {
                assertEquals(200, get(filter, LIST_PATH, CURRENT, VISITOR), "try " + i);
            }

            assertEquals(429, get(filter, LIST_PATH, "", OTHER_VISITOR), "the address's 3 spent");
            assertEquals(429, get(filter, LIST_PATH, null, null), "the same address budget");
        }
    }

    @Test
    void doFilter_keyedRateLimited_logNamesBudgetWordNoIpNoKey() throws Exception {
        RateLimitFilter visitorFirst = filter(10);
        for (int i = 0; i < 3; i++) {
            get(visitorFirst, LIST_PATH, CURRENT, VISITOR);
        }
        assertEquals(429, get(visitorFirst, LIST_PATH, CURRENT, VISITOR));
        RateLimitFilter keyFirst = filter(2);
        for (int i = 0; i < 2; i++) {
            get(keyFirst, LIST_PATH, NEXT, null);
        }
        assertEquals(429, get(keyFirst, LIST_PATH, NEXT, null));
        RateLimitFilter addressFirst = filter(10);
        for (int i = 0; i < 3; i++) {
            get(addressFirst, LIST_PATH, "w".repeat(40), VISITOR);
        }
        assertEquals(429, get(addressFirst, LIST_PATH, "w".repeat(40), VISITOR));

        List<String> words = new ArrayList<>();
        for (ILoggingEvent event : logs.list) {
            String message = event.getFormattedMessage();
            words.add(message.substring(message.indexOf("budget=") + "budget=".length(), message.indexOf(" [")));
            List<String> parts = new ArrayList<>(List.of(message));
            for (Object argument : event.getArgumentArray()) {
                parts.add(String.valueOf(argument));
            }
            for (String part : parts) {
                for (String secret : List.of(VISITOR, REMOTE, CURRENT, NEXT, "w".repeat(40), "203.0.113")) {
                    assertFalse(part.contains(secret), part);
                }
            }
            assertTrue(message.contains(CORRELATION_ID), message);
            assertTrue(message.contains("GET " + LIST_PATH), message);
        }
        assertEquals(List.of("visitor", "key", "address"), words);
    }

    @Test
    void constructor_badKeyForm_refusesToStart() {
        String withSpace = "c".repeat(20) + " " + "c".repeat(20);
        String withControl = "c".repeat(20) + "\t" + "c".repeat(20);
        String nonAscii = "c".repeat(39) + "é";
        Map<String, Map<String, String>> cases = Map.of(
                "31 characters", Map.of("app.security.rate-limit.service-keys.current", "c".repeat(31)),
                "a space", Map.of("app.security.rate-limit.service-keys.current", withSpace),
                "a control character", Map.of("app.security.rate-limit.service-keys.current", withControl),
                "not ASCII", Map.of("app.security.rate-limit.service-keys.current", nonAscii),
                "257 characters", Map.of("app.security.rate-limit.service-keys.current", "c".repeat(257)),
                "a next key of 31", Map.of("app.security.rate-limit.service-keys.current", CURRENT,
                        "app.security.rate-limit.service-keys.next", "n".repeat(31)));

        cases.forEach((name, values) -> {
            RateLimitProperties properties = bind(values);
            IllegalStateException refused = assertThrows(IllegalStateException.class, () -> build(properties), name);
            for (String value : values.values()) {
                assertFalse(refused.getMessage().contains(value), name);
            }
        });

        assertDoesNotThrow(() -> build(bind(Map.of("app.security.rate-limit.service-keys.current", " "))));
        assertDoesNotThrow(() -> build(bind(Map.of("app.security.rate-limit.service-keys.current", "c".repeat(32),
                "app.security.rate-limit.service-keys.next", "!".repeat(256)))));
    }

    @Test
    void toString_serviceKeys_holdsNoValue() {
        RateLimitProperties.ServiceKeys keys = new RateLimitProperties.ServiceKeys(CURRENT, null);
        RateLimitProperties properties = new RateLimitProperties(true, List.of(list(1_200)), keys);

        assertEquals("ServiceKeys[current=set, next=none]", keys.toString());
        assertFalse(properties.toString().contains(CURRENT), properties.toString());
        assertEquals("ServiceKeys[current=none, next=none]",
                new RateLimitProperties(true, List.of()).serviceKeys().toString());
    }

    private static RateLimitProperties.Rule list(int keyLimit) {
        return new RateLimitProperties.Rule("GET", LIST_PATH, 3, Duration.ofMinutes(1), "public-listing-list",
                keyLimit);
    }

    private static RateLimitFilter filter(int keyLimit) {
        return filter(keyLimit, new RateLimitProperties.ServiceKeys(CURRENT, NEXT));
    }

    private static RateLimitFilter filter(int keyLimit, RateLimitProperties.ServiceKeys keys) {
        return build(new RateLimitProperties(true, List.of(list(keyLimit), DETAIL), keys));
    }

    private static RateLimitFilter build(RateLimitProperties properties) {
        return new RateLimitFilter(properties, new TokenBucketRateLimiter(), JsonMapper.builder().build(), corsSource());
    }

    private static RateLimitProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bind("app.security.rate-limit", RateLimitProperties.class)
                .orElseThrow(() -> new AssertionError("rate-limit properties not bound"));
    }

    private static int get(RateLimitFilter filter, String path, String keyOrNull, String ipOrNull) throws Exception {
        return send(filter, path, keyOrNull, ipOrNull, null);
    }

    private static int send(RateLimitFilter filter, String path, String keyOrNull, String ipOrNull,
                            String forwardedForOrNull) throws Exception {
        return send(filter, "GET", path, keyOrNull, ipOrNull, forwardedForOrNull);
    }

    private static int send(RateLimitFilter filter, String method, String path, String keyOrNull, String ipOrNull,
                            String forwardedForOrNull) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr(REMOTE);
        if (keyOrNull != null) {
            request.addHeader(KEY_HEADER, keyOrNull);
        }
        if (ipOrNull != null) {
            request.addHeader(IP_HEADER, ipOrNull);
        }
        if (forwardedForOrNull != null) {
            request.addHeader("X-Forwarded-For", forwardedForOrNull);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response.getStatus();
    }

    private static CorsConfigurationSource corsSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowCredentials(true);
        configuration.setAllowedOrigins(List.of(ALLOWED_ORIGIN));
        configuration.addAllowedMethod("*");
        configuration.addAllowedHeader("*");
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
