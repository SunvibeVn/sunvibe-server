package vn.sunvibe.listing.core.presentation.exception;

import org.junit.jupiter.api.Test;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.method.MethodValidationResult;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import vn.sunvibe.listing.core.application.exception.ListingCursorException;
import vn.sunvibe.listing.core.presentation.controller.ListingListController;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.shared.dto.response.error.ValidationError;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The refused list cursor's body (listing-publish E06-S16a spec E06S16a-D4, 5.4; ST-12; ADR-010): 400
 * {@code VALIDATION_FAILED}, the fixed message, one entry {@code cursor} with the module's field message, equal to the
 * body of a {@code cursor} parameter of the list that breaks its pattern, so a limited caller cannot tell the two apart.
 * Beside the other handler tests, which stay untouched.
 */
class ListingExceptionHandlerListTest {

    private final ListingExceptionHandler handler = new ListingExceptionHandler();

    @Test
    void handleCursor_refusedCursor_sameAnswerAsMalformed() {
        ResponseEntity<ErrorResponse<ValidationError>> refused = handler.handleCursor(new ListingCursorException());
        ResponseEntity<ErrorResponse<ValidationError>> malformed = handler.handleParameterConstraint(
                new HandlerMethodValidationException(cursorBreaksItsPattern()));

        ErrorResponse<ValidationError> body = refused.getBody();
        assertAll(
                () -> assertEquals(HttpStatus.BAD_REQUEST, refused.getStatusCode()),
                () -> assertEquals("VALIDATION_FAILED", body.code()),
                () -> assertEquals("Validation failed.", body.message()),
                () -> assertEquals(List.of(new ValidationError("cursor", ListingExceptionHandler.FIELD_MESSAGE, null)),
                        body.errors()),
                () -> assertEquals(malformed.getStatusCode(), refused.getStatusCode()),
                () -> assertEquals(malformed.getHeaders(), refused.getHeaders()),
                () -> assertEquals(malformed.getBody(), body));
    }

    /** The result Spring's method validation gives for the list's {@code cursor} that breaks its pattern. */
    private static MethodValidationResult cursorBreaksItsPattern() {
        Method listings = Arrays.stream(ListingListController.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("listings"))
                .findFirst()
                .orElseThrow();
        Parameter[] parameters = listings.getParameters();
        int cursor = -1;
        for (int index = 0; index < parameters.length; index++) {
            RequestParam requestParam = parameters[index].getAnnotation(RequestParam.class);
            if (requestParam != null && "cursor".equals(requestParam.name())) {
                cursor = index;
            }
        }
        return MethodValidationResult.create(new Object(), listings,
                List.of(new ParameterValidationResult(new MethodParameter(listings, cursor), "abc",
                        List.of(new DefaultMessageSourceResolvable(new String[]{"Pattern"}, "must match")),
                        null, null, null, (error, type) -> null)));
    }
}
