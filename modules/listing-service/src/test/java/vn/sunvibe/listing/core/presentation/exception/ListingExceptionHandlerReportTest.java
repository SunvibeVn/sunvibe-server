package vn.sunvibe.listing.core.presentation.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import vn.sunvibe.listing.core.domain.exception.ListingReportValueException;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.shared.dto.response.error.ValidationError;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The error body of a report value refused by a domain rule (listing-detail E07-S2 spec 4.1, 5.4; ADR-010): 400
 * {@code VALIDATION_FAILED}, the fixed message, one entry naming the field with the module's field message, the same
 * body a bean rule gives; never the value. Beside the other handler tests, which stay untouched.
 */
class ListingExceptionHandlerReportTest {

    private final ListingExceptionHandler handler = new ListingExceptionHandler();

    @Test
    void handleReportValue_field_validationFailedOneEntryNoValue() {
        ResponseEntity<ErrorResponse<ValidationError>> answer =
                handler.handleReportValue(new ListingReportValueException("contact"));

        ErrorResponse<ValidationError> body = answer.getBody();
        assertAll(
                () -> assertEquals(HttpStatus.BAD_REQUEST, answer.getStatusCode()),
                () -> assertEquals("VALIDATION_FAILED", body.code()),
                () -> assertEquals("Validation failed.", body.message()),
                () -> assertEquals(List.of(new ValidationError("contact", "This value is not accepted.", null)),
                        body.errors()),
                () -> assertEquals(ListingExceptionHandler.FIELD_MESSAGE, body.errors().getFirst().message()));
    }
}
