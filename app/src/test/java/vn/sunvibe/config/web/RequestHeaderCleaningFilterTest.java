package vn.sunvibe.config.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.OrderUtils;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.firewall.StrictHttpFirewall;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import vn.sunvibe.auth.core.infrastructure.security.ratelimit.RateLimitFilter;

/** A header value is cleaned before it is read, and a request that needs no cleaning is not changed at all. */
class RequestHeaderCleaningFilterTest {

    /** Every character a header can hold: the server reads one per byte. */
    private static final int ONE_BYTE_CHARACTERS = 256;

    private final RequestHeaderCleaningFilter filter = new RequestHeaderCleaningFilter();
    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/anything");

    @Test
    void headersWithoutAControlCharacter_requestPassesAsItIs() throws Exception {
        request.addHeader("Authorization", "Bearer abc.def-_.ghi");
        request.addHeader("Origin", "http://localhost:3000");
        request.addHeader("Cookie", "sv_refresh=abc");
        request.addHeader("X-Forwarded-For", "203.0.113.7, 10.0.0.1");
        request.addHeader("If-Match", "\"7\"");
        request.addHeader("Content-Digest", "sha-256=:YWJj:");
        request.addHeader("Idempotency-Key", "first-try");
        request.addHeader("X-With-Tab", "a\tb");
        request.addHeader("X-Vietnamese", oneCharacterPerByte("Cà phê"));
        request.addHeader("X-Empty", "");

        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);

        assertSame(request, chain.getRequest());
        assertSame(response, chain.getResponse());
    }

    @Test
    void everyCharacter_onlyControlCharactersAreReplaced() throws Exception {
        for (char character = 0; character < ONE_BYTE_CHARACTERS; character++) {
            MockHttpServletRequest one = new MockHttpServletRequest("GET", "/api/v1/anything");
            one.addHeader("X-Any", "a" + character + "b");

            String read = filtered(one).getHeader("X-Any");

            boolean control = character != '\t' && (character < 0x20 || character >= 0x7F && character < 0xA0);
            assertEquals(control ? "a\uFFFDb" : "a" + character + "b", read, "character " + (int) character);
        }
    }

    /** So a refused key, token or origin is not turned into an accepted one. */
    @Test
    void cleanedValue_isNoValueAClientCanSend() throws Exception {
        request.addHeader("Authorization", "Bearer abc\u0085def");

        String read = filtered(request).getHeader("Authorization");

        assertFalse(StandardCharsets.ISO_8859_1.newEncoder().canEncode(read));
        assertEquals("Bearer abc\uFFFDdef", read);
    }

    @Test
    void oneHeaderCleaned_everyWayToReadIt_andTheOthersKeepTheirValue() throws Exception {
        request.addHeader("X-Two", "first\u009d");
        request.addHeader("X-Two", "second");
        request.addHeader("Authorization", "Bearer abc.def.ghi");
        request.setContentType("text/plain; name=\u0085");

        HttpServletRequest read = filtered(request);

        assertNotSame(request, read);
        assertEquals("first\uFFFD", read.getHeader("x-two"));
        assertEquals(List.of("first\uFFFD", "second"), Collections.list(read.getHeaders("X-Two")));
        assertEquals("Bearer abc.def.ghi", read.getHeader("Authorization"));
        assertEquals("text/plain; name=\uFFFD", read.getContentType());
        assertNull(read.getHeader("X-Missing"));
        assertFalse(read.getHeaders("X-Missing").hasMoreElements());
        assertEquals(Collections.list(request.getHeaderNames()), Collections.list(read.getHeaderNames()));
    }

    /** CORS, for one, repeats a request value; the server cannot write the replacement character into a header. */
    @Test
    void answerThatRepeatsACleanedValue_holdsOnlyCharactersTheServerCanWrite() throws Exception {
        request.addHeader("X-Any", "a\u0085b");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (read, answer) -> {
            String value = ((HttpServletRequest) read).getHeader("X-Any");
            ((HttpServletResponse) answer).setHeader("X-Set", value);
            ((HttpServletResponse) answer).addHeader("X-Added", value);
            ((HttpServletResponse) answer).addHeader("X-Added", "plain");
            answer.setContentType("text/plain;v=\"" + value + "\"");
        });

        assertEquals("a?b", response.getHeader("X-Set"));
        assertEquals(List.of("a?b", "plain"), response.getHeaders("X-Added"));
        assertEquals("text/plain;v=\"a?b\"", response.getContentType());
    }

    /** The firewall of Spring Security refuses a control character with an exception when the value is read. */
    @Test
    void cleanedValue_passesTheFirewall() throws Exception {
        for (char character = 0; character < ONE_BYTE_CHARACTERS; character++) {
            MockHttpServletRequest one = new MockHttpServletRequest("GET", "/api/v1/anything");
            one.addHeader("X-Any", "a" + character + "b");

            HttpServletRequest behindTheFirewall = new StrictHttpFirewall().getFirewalledRequest(filtered(one));

            assertEquals(3, behindTheFirewall.getHeader("X-Any").length(), "character " + (int) character);
        }
    }

    @Test
    void errorDispatch_isCleanedToo() throws Exception {
        request.setDispatcherType(DispatcherType.ERROR);
        request.addHeader("Accept", "\u0085");

        assertEquals("\uFFFD", filtered(request).getHeader("Accept"));
    }

    @Test
    void order_afterTheCorrelationIdAndBeforeTheRateLimit() {
        int order = OrderUtils.getOrder(RequestHeaderCleaningFilter.class);

        assertTrue(order > OrderUtils.getOrder(CorrelationIdFilter.class));
        assertTrue(order < OrderUtils.getOrder(RateLimitFilter.class));
    }

    private HttpServletRequest filtered(HttpServletRequest incoming) throws Exception {
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(incoming, new MockHttpServletResponse(), chain);
        return (HttpServletRequest) chain.getRequest();
    }

    private static String oneCharacterPerByte(String text) {
        return new String(text.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);
    }
}
