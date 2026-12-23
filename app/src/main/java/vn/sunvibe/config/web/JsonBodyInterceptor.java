package vn.sunvibe.config.web;

import java.util.Arrays;
import java.util.List;

import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Refuses a form where an operation takes a {@code @RequestBody}, before the form is read. No body of this API is a form,
 * and Spring MVC would build one from the request parameters first and refuse it after. The exception is the one Spring
 * MVC throws for any other body that is not JSON, so the module's handler answers the same 415.
 * <p>
 * An interceptor and not a filter: it runs after the filter chain, so the 401, the 403 of a path rule, the 429 and the
 * answers of the module filters come first. A role checked by {@code @PreAuthorize} comes after the body, as for any body
 * Spring MVC refuses. It knows the operation, so one without a {@code @RequestBody} (a bodyless POST, a photo upload) is
 * left alone.
 */
class JsonBodyInterceptor implements HandlerInterceptor {

    /** The one body type the contract names, for the {@code Accept} header of the answer. */
    private static final List<MediaType> SUPPORTED = List.of(MediaType.APPLICATION_JSON);

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws HttpMediaTypeNotSupportedException {
        if (isForm(request) && handler instanceof HandlerMethod operation && takesBody(operation)) {
            throw new HttpMediaTypeNotSupportedException(MediaType.APPLICATION_FORM_URLENCODED, SUPPORTED,
                    HttpMethod.valueOf(request.getMethod()));
        }
        return true;
    }

    /** The content type test of Spring's {@code ServletServerHttpRequest}, which also asks for POST and no query string. */
    private static boolean isForm(HttpServletRequest request) {
        String contentType = request.getContentType();
        return contentType != null && contentType.contains(MediaType.APPLICATION_FORM_URLENCODED_VALUE);
    }

    private static boolean takesBody(HandlerMethod operation) {
        return Arrays.stream(operation.getMethodParameters())
                .anyMatch(parameter -> parameter.hasParameterAnnotation(RequestBody.class));
    }
}
