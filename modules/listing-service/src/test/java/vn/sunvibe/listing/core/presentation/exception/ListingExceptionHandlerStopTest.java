package vn.sunvibe.listing.core.presentation.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import vn.sunvibe.listing.core.domain.exception.ListingStateException;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.shared.dto.response.error.ValidationError;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The error body of a stop command refused by the listing's state (listing-publish E06-S8 spec E06S8-D11, ST-28; plan
 * E06S8-P4; ADR-010): 409 {@code LISTING_STATE_CONFLICT}, a fixed message, no entry. Beside the other handler tests,
 * which stay untouched.
 */
class ListingExceptionHandlerStopTest {

    private final ListingExceptionHandler handler = new ListingExceptionHandler();

    @Test
    void stateConflict_409FixedMessageNoEntry() {
        ResponseEntity<ErrorResponse<ValidationError>> answer = handler.handleListingState(new ListingStateException());

        assertEquals(HttpStatus.CONFLICT, answer.getStatusCode());
        assertEquals("LISTING_STATE_CONFLICT", answer.getBody().code());
        assertEquals(ListingExceptionHandler.STATE_CONFLICT, answer.getBody().code());
        assertEquals("The command does not apply to the listing's state.", answer.getBody().message());
        assertEquals(List.of(), answer.getBody().errors());
    }
}
