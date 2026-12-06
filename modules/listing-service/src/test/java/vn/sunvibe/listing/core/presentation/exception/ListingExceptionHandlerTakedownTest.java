package vn.sunvibe.listing.core.presentation.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import vn.sunvibe.listing.core.application.exception.ListingRefusedException;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.shared.dto.response.error.ValidationError;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The error body of an approval whose handling reason does not match the open takedown marks (listing-publish E06-S9 spec
 * E06S9-D11; plan E06S9-P4; ADR-010): 409 {@code TAKEDOWN_HANDLING_MISMATCH}, its fixed message and one entry naming the
 * side, {@code handlingNote.REQUIRED} or {@code handlingNote.NOT_EXPECTED}. Beside the other handler tests, which stay
 * untouched.
 */
class ListingExceptionHandlerTakedownTest {

    private static final String MESSAGE = "The handling reason does not match the open takedown marks.";

    private final ListingExceptionHandler handler = new ListingExceptionHandler();

    @Test
    void takedownHandlingMismatch_409CodeAndOneEntry() {
        for (ListingRefusedException.HandlingEntry entry : ListingRefusedException.HandlingEntry.values()) {
            ResponseEntity<ErrorResponse<ValidationError>> answer = handler.handleRefused(
                    ListingRefusedException.takedownHandlingMismatch(entry));

            assertEquals(HttpStatus.CONFLICT, answer.getStatusCode(), entry.name());
            assertEquals("TAKEDOWN_HANDLING_MISMATCH", answer.getBody().code(), entry.name());
            assertEquals(MESSAGE, answer.getBody().message(), entry.name());
            assertEquals(List.of(ValidationError.of("handlingNote." + entry.name(), MESSAGE)), answer.getBody().errors(),
                    entry.name());
        }
    }
}
