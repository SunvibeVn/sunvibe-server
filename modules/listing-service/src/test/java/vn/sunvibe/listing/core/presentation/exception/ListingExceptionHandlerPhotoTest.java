package vn.sunvibe.listing.core.presentation.exception;

import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.ResponseEntity;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException.Reason;
import vn.sunvibe.listing.core.application.exception.PhotoContentTooLargeException;
import vn.sunvibe.listing.core.application.exception.PhotoRateLimitedException;
import vn.sunvibe.listing.core.application.exception.PhotoRequestMalformedException;
import vn.sunvibe.listing.core.application.exception.PhotoServerBusyException;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.domain.exception.PhotoDetailsException;
import vn.sunvibe.listing.core.domain.exception.PhotoUploadKeyTakenException;
import vn.sunvibe.listing.core.domain.exception.RevisionNotSubmittableException;
import vn.sunvibe.listing.core.domain.model.listing.RevisionPart;
import vn.sunvibe.listing.core.domain.model.listing.RevisionRule;
import vn.sunvibe.listing.core.domain.model.listing.RevisionViolation;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRule;
import vn.sunvibe.listing.core.domain.model.photo.PhotoViolation;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.shared.dto.response.error.ValidationError;
import vn.sunvibe.shared.transaction.ChangeInProgressException;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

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
                        new RevisionViolation(RevisionPart.PHOTO_FILE, RevisionRule.NOT_READY),
                        new RevisionViolation(RevisionPart.PHOTO_CAPTION, RevisionRule.LINK))));

        assertEquals(422, answer.getStatusCode().value());
        assertEquals("REVISION_NOT_SUBMITTABLE", answer.getBody().code());
        assertEquals(List.of(
                ValidationError.of("title.REQUIRED", "Required."),
                ValidationError.of("feeName.2.EMAIL", "Holds an e-mail address."),
                ValidationError.of("photoCover.REQUIRED", "Required."),
                ValidationError.of("photoFile.NOT_READY", "Every photo must be ready."),
                ValidationError.of("photoCaption.LINK", "Holds a link.")), answer.getBody().errors());
    }

    /** Every reason the services throw; PHOTO_DETAILS_REFUSED is the name of the details' answer, below. */
    @Test
    void photoRefused_eachReason_409ItsCode() {
        Set<Reason> thrown = EnumSet.complementOf(EnumSet.of(Reason.PHOTO_DETAILS_REFUSED));
        assertEquals(Set.of("ADVERTISING_RIGHT_OFF", "PHOTO_PERMISSION_OFF", "EXTERIOR_PERMISSION_OFF",
                        "PHOTO_LIMIT_REACHED", "MEDIA_UPLOAD_DISABLED", "IDEMPOTENCY_KEY_REUSED", "MEDIA_CONTENT_ALREADY_RECEIVED",
                        "MEDIA_UPLOAD_EXPIRED", "MEDIA_UPLOAD_IN_PROGRESS", "PHOTO_SAME_AS_SURVEY",
                        "PHOTO_SAME_AS_OTHER_PROPERTY", "PHOTO_LIST_CHANGED", "PHOTO_NOT_REUSABLE", "PHOTO_NOT_IN_REVISION",
                        "MEDIA_INTAKE_PAUSED", "MEDIA_NOT_AVAILABLE", "MEDIA_SERVING_DISABLED"),
                Set.copyOf(thrown.stream().map(Enum::name).toList()));

        for (Reason reason : thrown) {
            ResponseEntity<ErrorResponse<ValidationError>> answer =
                    handler.handlePhotoRefused(new ListingPhotoRefusedException(reason));

            assertAnswer(answer, statusOf(reason), reason.name(), reason.message(), List.of());
            assertEquals(retryAfterOf(reason), answer.getHeaders().getFirst("Retry-After"), reason.name());
        }
    }

    /** 409, but for a photo a return names wrongly and for what ends without the caller (E06-S13 spec 4.2, 4.5, 4.6). */
    private static int statusOf(Reason reason) {
        return switch (reason) {
            case PHOTO_NOT_IN_REVISION -> 422;
            case MEDIA_INTAKE_PAUSED, MEDIA_SERVING_DISABLED -> 503;
            default -> 409;
        };
    }

    /** Only where waiting helps. */
    private static String retryAfterOf(Reason reason) {
        return statusOf(reason) == 503 ? "60" : null;
    }

    @Test
    void photoDetails_entries_422FieldRuleNoValue() {
        ResponseEntity<ErrorResponse<ValidationError>> answer = handler.handlePhotoDetails(new PhotoDetailsException(
                List.of(PhotoViolation.capturedOn(PhotoRule.IN_FUTURE), PhotoViolation.capturedOn(PhotoRule.TOO_EARLY),
                        PhotoViolation.photographer(), PhotoViolation.caption(RevisionRule.PHONE_NUMBER),
                        PhotoViolation.caption(RevisionRule.EMAIL), PhotoViolation.caption(RevisionRule.LINK),
                        PhotoViolation.caption(RevisionRule.SOCIAL_HANDLE),
                        PhotoViolation.caption(RevisionRule.FORBIDDEN_WORD))));

        assertAnswer(answer, 422, "PHOTO_DETAILS_REFUSED", Reason.PHOTO_DETAILS_REFUSED.message(), List.of(
                ValidationError.of("capturedOn.IN_FUTURE", "After today."),
                ValidationError.of("capturedOn.TOO_EARLY", "More than 60 days before today."),
                ValidationError.of("photographerId.NOT_ACTIVE_STAFF", "Not an active staff account."),
                ValidationError.of("caption.PHONE_NUMBER", "Holds what reads as a phone number."),
                ValidationError.of("caption.EMAIL", "Holds an e-mail address."),
                ValidationError.of("caption.LINK", "Holds a link."),
                ValidationError.of("caption.SOCIAL_HANDLE", "Holds a social or chat account."),
                ValidationError.of("caption.FORBIDDEN_WORD", "Holds a word a listing may not use.")));
    }

    @Test
    void requestMalformed_mediaTypeOrField_415Or400() {
        String unsupported = "The request cannot be processed.";
        assertAnswer(handler.handlePhotoRequestMalformed(new PhotoRequestMalformedException("Content-Type", true)), 415,
                "MALFORMED_REQUEST", unsupported, List.of(ValidationError.of("Content-Type", unsupported)));

        String unreadable = "Request body could not be read.";
        for (String field : List.of("Content-Length", "Content-Digest", "body")) {
            assertAnswer(handler.handlePhotoRequestMalformed(new PhotoRequestMalformedException(field, false)), 400,
                    "MALFORMED_REQUEST", unreadable, List.of(ValidationError.of(field, unreadable)));
        }
    }

    @Test
    void contentTooLarge_413PayloadTooLarge() {
        assertAnswer(handler.handlePhotoContentTooLarge(new PhotoContentTooLargeException()), 413, "PAYLOAD_TOO_LARGE",
                "The photo is larger than 20 MB.", List.of());
    }

    @Test
    void uploadKeyTaken_409KeyReused() {
        assertAnswer(handler.handlePhotoUploadKeyTaken(
                        new PhotoUploadKeyTakenException(new IllegalStateException("row text"))), 409,
                "IDEMPOTENCY_KEY_REUSED", Reason.IDEMPOTENCY_KEY_REUSED.message(), List.of());
    }

    @Test
    void rateLimited_recordsOrBodies_429FieldRetryAfter() {
        String message = "Too many photo requests. Try again later.";
        for (String field : List.of("records", "bodies")) {
            ResponseEntity<ErrorResponse<ValidationError>> answer =
                    handler.handlePhotoRateLimited(new PhotoRateLimitedException(field, 754));

            assertAnswer(answer, 429, "RATE_LIMITED", message, List.of(ValidationError.of(field, message)));
            assertEquals("754", answer.getHeaders().getFirst("Retry-After"));
        }
    }

    /** SV-472: no entry names a field, for the same request may be sent again; the lock's own error stays out of it. */
    @Test
    void changeInProgress_503RetryAfter() {
        ResponseEntity<ErrorResponse<ValidationError>> answer = handler.handleChangeInProgress(
                new ChangeInProgressException(new CannotAcquireLockException("held")));

        assertAnswer(answer, 503, "CHANGE_IN_PROGRESS",
                "Somebody is changing this right now. Nothing was stored. Try again.", List.of());
        assertEquals("2", answer.getHeaders().getFirst("Retry-After"));
    }

    @Test
    void serverBusy_503RetryAfterTen() {
        ResponseEntity<ErrorResponse<ValidationError>> answer =
                handler.handlePhotoServerBusy(new PhotoServerBusyException());

        assertAnswer(answer, 503, "MEDIA_SERVER_BUSY", "The server is busy. Try again in a moment.", List.of());
        assertEquals("10", answer.getHeaders().getFirst("Retry-After"));
    }

    /** The store's own message and cause stay out of the answer. */
    @Test
    void storeUnavailable_503RetryAfterTen() {
        ResponseEntity<ErrorResponse<ValidationError>> answer = handler.handlePhotoStoreUnavailable(
                new PhotoStoreUnavailableException(new IllegalStateException("bucket-0000")));

        assertAnswer(answer, 503, "MEDIA_STORE_UNAVAILABLE", "Photo storage is unavailable. Try again later.",
                List.of());
        assertEquals("10", answer.getHeaders().getFirst("Retry-After"));
    }

    @Test
    void bodyTooLarge_413() {
        assertAnswer(handler.handlePhotoBodyTooLarge(new PhotoBodyTooLargeException()), 413, "PAYLOAD_TOO_LARGE",
                "Request body is larger than 16 KiB.", List.of());
    }

    private static void assertAnswer(ResponseEntity<ErrorResponse<ValidationError>> answer, int status, String code,
                                     String message, List<ValidationError> entries) {
        assertEquals(status, answer.getStatusCode().value(), code);
        assertEquals(code, answer.getBody().code());
        assertEquals(message, answer.getBody().message(), code);
        assertEquals(entries, answer.getBody().errors(), code);
        assertNull(answer.getHeaders().getFirst("Connection"), "the controller decides whether the connection closes");
        assertFalse(answer.getBody().toString().contains("row text"), code);
    }
}
