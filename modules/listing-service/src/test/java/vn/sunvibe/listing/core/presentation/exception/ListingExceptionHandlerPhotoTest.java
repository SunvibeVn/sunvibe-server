package vn.sunvibe.listing.core.presentation.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import vn.sunvibe.listing.core.domain.exception.RevisionNotSubmittableException;
import vn.sunvibe.listing.core.domain.model.listing.RevisionPart;
import vn.sunvibe.listing.core.domain.model.listing.RevisionRule;
import vn.sunvibe.listing.core.domain.model.listing.RevisionViolation;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.shared.dto.response.error.ValidationError;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The error bodies of the photo operations and of a submission's photo problems (listing-publish E06-S11 spec 4.7, 5.9;
 * ADR-010): a stable code, a fixed message and fixed entries, never a caption or another value of the request.
 */
class ListingExceptionHandlerPhotoTest {

    private final ListingExceptionHandler handler = new ListingExceptionHandler();

    @Test
    void notSubmittable_photoParts_lowerCamelFields() {
        ResponseEntity<ErrorResponse<ValidationError>> answer =
                handler.handleNotSubmittable(new RevisionNotSubmittableException(List.of(
                        new RevisionViolation(RevisionPart.TITLE, RevisionRule.REQUIRED),
                        new RevisionViolation(RevisionPart.FEE_NAME, RevisionRule.EMAIL, 2),
                        new RevisionViolation(RevisionPart.PHOTO_COVER, RevisionRule.REQUIRED),
                        new RevisionViolation(RevisionPart.PHOTO_CAPTION, RevisionRule.LINK))));

        assertEquals(422, answer.getStatusCode().value());
        assertEquals("REVISION_NOT_SUBMITTABLE", answer.getBody().code());
        assertEquals(List.of(
                ValidationError.of("title.REQUIRED", "Required."),
                ValidationError.of("feeName.2.EMAIL", "Holds an e-mail address."),
                ValidationError.of("photoCover.REQUIRED", "Required."),
                ValidationError.of("photoCaption.LINK", "Holds a link.")), answer.getBody().errors());
    }
}
