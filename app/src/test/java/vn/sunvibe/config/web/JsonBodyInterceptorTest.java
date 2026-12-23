package vn.sunvibe.config.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.firewall.StrictHttpFirewall;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.method.HandlerMethod;

import jakarta.servlet.http.HttpServletRequest;
import vn.sunvibe.acquisition.core.presentation.controller.OwnerIntakeController;
import vn.sunvibe.acquisition.core.presentation.exception.AcquisitionExceptionHandler;
import vn.sunvibe.listing.core.presentation.controller.ListingPhotoContentController;
import vn.sunvibe.listing.core.presentation.controller.ListingReportController;
import vn.sunvibe.survey.core.presentation.controller.media.SurveyMediaContentController;

/** A form is refused before it is read, by an operation that takes a {@code @RequestBody} and by no other. */
class JsonBodyInterceptorTest {

    private static final String FORM = "application/x-www-form-urlencoded";

    private final JsonBodyInterceptor interceptor = new JsonBodyInterceptor();

    /** The public intake takes a JSON body; the answer it gives is in {@link #form_publicIntake_isAnswered415}. */
    @ParameterizedTest
    @ValueSource(strings = { FORM, FORM + ";charset=UTF-8", FORM + ";;" })
    void form_operationWithABody_isRefused(String contentType) {
        HttpMediaTypeNotSupportedException refusal = assertThrows(HttpMediaTypeNotSupportedException.class,
                () -> handle("POST", contentType, operation(OwnerIntakeController.class, "submit")));

        assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, refusal.getStatusCode());
        assertEquals(MediaType.APPLICATION_FORM_URLENCODED, refusal.getContentType());
        assertEquals(List.of(MediaType.APPLICATION_JSON), refusal.getHeaders().getAccept());
    }

    /** Behind the firewall and through the module's own handler. Its contract names no 415, so not over HTTP. */
    @ParameterizedTest
    @ValueSource(strings = { "field=1", "field%0AName=1" })
    void form_publicIntake_isAnswered415(String form) throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new OwnerIntakeController(null, null, null))
                .setControllerAdvice(new AcquisitionExceptionHandler()).addInterceptors(interceptor)
                .addFilters((request, response, chain) -> chain.doFilter(
                        new StrictHttpFirewall().getFirewalledRequest((HttpServletRequest) request), response))
                .build();

        mvc.perform(post("/api/v1/public/owner-intake-requests").contentType(FORM).content(form))
                .andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"))
                .andExpect(jsonPath("$.errors").isEmpty());
    }

    /** Spring MVC decides on any other type itself, a missing one included. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "application/json", "application/json;charset=UTF-8", "text/plain", "multipart/form-data",
            "not a type" })
    void otherContentType_isLeftToSpring(String contentType) throws Exception {
        assertTrue(handle("POST", contentType, operation(OwnerIntakeController.class, "submit")));
    }

    @Test
    void form_operationThatReadsNoBodyOrStreamsIt_isLeftAlone() throws Exception {
        for (Class<?> controller : List.of(ListingReportController.class, ListingPhotoContentController.class,
                SurveyMediaContentController.class)) {
            for (HandlerMethod operation : operations(controller)) {
                assertTrue(handle("PUT", FORM, operation), operation.toString());
            }
        }
    }

    @Test
    void form_handlerThatIsNoOperation_isLeftAlone() throws Exception {
        assertTrue(handle("POST", FORM, new Object()));
    }

    private boolean handle(String method, String contentType, Object handler) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, "/api/v1/anything") {
            @Override
            public java.util.Map<String, String[]> getParameterMap() {
                throw new AssertionError("the form was read");
            }
        };
        request.setContentType(contentType);
        return interceptor.preHandle((HttpServletRequest) request, new MockHttpServletResponse(), handler);
    }

    private static HandlerMethod operation(Class<?> controller, String name) {
        return operations(controller).stream().filter(method -> method.getMethod().getName().equals(name)).findFirst()
                .orElseThrow();
    }

    private static List<HandlerMethod> operations(Class<?> controller) {
        List<HandlerMethod> operations = Arrays.stream(controller.getDeclaredMethods())
                .filter(method -> java.lang.reflect.Modifier.isPublic(method.getModifiers()))
                .map(method -> new HandlerMethod(new Object(), method)).toList();
        assertFalse(operations.isEmpty());
        return operations;
    }
}
