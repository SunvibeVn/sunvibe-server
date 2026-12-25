package vn.sunvibe.listing.core.presentation.exception;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.MethodParameter;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import vn.sunvibe.listing.core.application.exception.ListingCursorException;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException;
import vn.sunvibe.listing.core.application.exception.ListingRefusedException;
import vn.sunvibe.listing.core.application.exception.PhotoContentTooLargeException;
import vn.sunvibe.listing.core.application.exception.PhotoRateLimitedException;
import vn.sunvibe.listing.core.application.exception.PhotoRequestMalformedException;
import vn.sunvibe.listing.core.application.exception.PhotoServerBusyException;
import vn.sunvibe.listing.core.application.exception.PhotoVariantUnknownException;
import vn.sunvibe.listing.core.application.exception.ReviewerNotIndependentException;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.domain.exception.ListingChangedException;
import vn.sunvibe.listing.core.domain.exception.ListingCodeTakenException;
import vn.sunvibe.listing.core.domain.exception.ListingReportValueException;
import vn.sunvibe.listing.core.domain.exception.ListingStateException;
import vn.sunvibe.listing.core.domain.exception.PhotoDetailsException;
import vn.sunvibe.listing.core.domain.exception.PhotoUploadKeyTakenException;
import vn.sunvibe.listing.core.domain.exception.RevisionNotSubmittableException;
import vn.sunvibe.listing.core.domain.exception.RevisionStateException;
import vn.sunvibe.listing.core.domain.model.listing.DisplayReason;
import vn.sunvibe.listing.core.domain.model.listing.RevisionPart;
import vn.sunvibe.listing.core.domain.model.listing.RevisionRule;
import vn.sunvibe.listing.core.domain.model.listing.RevisionViolation;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRule;
import vn.sunvibe.listing.core.domain.model.photo.PhotoViolation;
import vn.sunvibe.listing.core.presentation.controller.ListingController;
import vn.sunvibe.shared.constant.error.ErrorCode;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.shared.dto.response.error.ValidationError;
import vn.sunvibe.shared.logging.CorrelationId;
import vn.sunvibe.shared.transaction.ChangeInProgressException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static vn.sunvibe.shared.exception.ApiErrorSupport.isClientDisconnect;

/**
 * ADR-010 error bodies of the listing endpoints (listing-publish E06-S1 spec section 4, E06S1-P3). No message quotes a
 * value of the request or of a row; an entry names a field or a reason group only, and nothing names a lead or a
 * listing. The class runs before the global handler, and within it the most specific exception type wins over the
 * catch-all.
 */
@RestControllerAdvice(basePackageClasses = ListingController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
public class ListingExceptionHandler {

    /**
     * listing BR-5: the message of the one "not found" body, which the public path's filter writes too, so a hidden
     * listing and a refused code answer alike (listing-publish E06-S7 spec E06S7-D8).
     */
    public static final String NOT_FOUND_MESSAGE = "The resource was not found.";
    static final String FIELD_MESSAGE = "This value is not accepted.";
    static final String GROUP_MESSAGE = "This group stops the listing.";
    static final String CONFLICT_MESSAGE = "Something changed at the same time. Try again.";
    static final String NOT_SUBMITTABLE = "REVISION_NOT_SUBMITTABLE";
    static final String NOT_INDEPENDENT = "REVIEWER_NOT_INDEPENDENT";
    static final String STATE_CONFLICT = "LISTING_STATE_CONFLICT";
    static final String REASON_MESSAGE = "This reason stops the decision.";
    static final String DISPLAY_REASON_MESSAGE = "This reason stops the put live.";
    private static final HttpStatusCode UNPROCESSABLE = HttpStatusCode.valueOf(422);
    /** listing-publish E06-S11 spec 4.3 row 18. */
    private static final long STORE_RETRY_AFTER_SECONDS = 10;

    /**
     * A refused listing command: the reason's status, code and message, and one entry per reason group in order; a
     * refused put live (E06-S6 spec E06S6-D19) has one entry per display reason in its fixed order, E05's groups right
     * after {@code reasons.ADVERTISING_RIGHT}; a handling mismatch (E06-S9 spec E06S9-D11) has the one entry
     * {@code handlingNote.REQUIRED} or {@code handlingNote.NOT_EXPECTED}. Every other refusal's body is as before.
     */
    @ExceptionHandler(ListingRefusedException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleRefused(ListingRefusedException e) {
        ListingRefusedException.Reason reason = e.reason();
        List<ValidationError> groups = e.groups().stream()
                .map(group -> ValidationError.of("reasonGroups." + group.name(), GROUP_MESSAGE))
                .toList();
        List<ValidationError> entries = groups;
        if (!e.displayReasons().isEmpty()) {
            entries = new ArrayList<>();
            for (DisplayReason displayReason : e.displayReasons()) {
                entries.add(ValidationError.of("reasons." + displayReason.name(), DISPLAY_REASON_MESSAGE));
                if (displayReason == DisplayReason.ADVERTISING_RIGHT) {
                    entries.addAll(groups);
                }
            }
        }
        if (e.handlingEntryOrNull() != null) {
            // listing-publish E06-S9 spec E06S9-D11 (plan E06S9-P4): the side of the handling reason that does not match
            entries = List.of(ValidationError.of("handlingNote." + e.handlingEntryOrNull().name(), reason.message()));
        }
        return ResponseEntity.status(reason.status()).body(ErrorResponse.of(reason.name(), reason.message(), entries));
    }

    /** listing BR-5: unknown, malformed and out of scope answer one body, naming nothing. */
    @ExceptionHandler(ListingNotFoundException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleNotFound(ListingNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ErrorResponse.of(ErrorCode.NOT_FOUND, NOT_FOUND_MESSAGE, List.of()));
    }

    /**
     * listing-publish E06S16a-D4: a limited caller's cursor that names no listing they may read answers as a cursor
     * that breaks its pattern does, byte for byte, so the answer tells nothing of the listing it names.
     */
    @ExceptionHandler(ListingCursorException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleCursor(ListingCursorException e) {
        return invalidParameters(List.of("cursor"));
    }

    /** listing-detail BR-15: a concurrent insert of the same code (one in 10^12) is a conflict the caller may retry. */
    @ExceptionHandler(ListingCodeTakenException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleCodeTaken(ListingCodeTakenException e) {
        return conflict();
    }

    /**
     * listing section 3.3, listing-publish BR-6 (E06-S2 spec section 4, plan E06S2-P8): a revision's status refuses the
     * command; the reason's name is the code, its message fixed, no entry.
     */
    @ExceptionHandler(RevisionStateException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleRevisionState(RevisionStateException e) {
        String message = switch (e.reason()) {
            case REVISION_NOT_DRAFT -> "The revision is not a draft.";
            case REVISION_NOT_PENDING -> "The revision is not waiting for review.";
            case OPEN_REVISION_EXISTS -> "The listing already has an open revision.";
            case REVISION_NOT_COPYABLE -> "The revision cannot be copied.";
            case REVISION_NOT_APPROVED -> "The revision is not approved.";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ErrorResponse.of(e.reason().name(), message, List.of()));
    }

    /**
     * listing section 3.2, listing-publish US-8, BR-12 (E06-S8 spec E06S8-D11, plan E06S8-P4): a stop command does not
     * apply to the listing's state; a stable code, a fixed message, no entry.
     */
    @ExceptionHandler(ListingStateException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleListingState(ListingStateException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ErrorResponse.of(STATE_CONFLICT,
                "The command does not apply to the listing's state.", List.of()));
    }

    /**
     * listing-publish US-2 AC-4, E-4 (E06-S2 spec E06S2-D7, plan E06S2-P8): 422 with one entry per violation, in order,
     * its field {@code <part>.<rule>} and a fixed message per rule; never the text that broke a rule. A fee name's entry
     * is {@code feeName.<position>.<rule>} (E06-S7 spec 4.3, E06S7-D10, E-20); the photos' entries are
     * {@code photoCover.REQUIRED}, {@code photoFile.NOT_READY} (E06-S13 spec 3.3) and {@code photoCaption.<rule>}, naming
     * no photo (E06-S11 spec 3.4).
     */
    @ExceptionHandler(RevisionNotSubmittableException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleNotSubmittable(RevisionNotSubmittableException e) {
        List<ValidationError> entries = e.violations().stream()
                .map(violation -> ValidationError.of(fieldOf(violation), ruleMessage(violation.rule())))
                .toList();
        return ResponseEntity.status(UNPROCESSABLE)
                .body(ErrorResponse.of(NOT_SUBMITTABLE, "The revision cannot be submitted.", entries));
    }

    /**
     * listing-publish BR-7, US-4 AC-4 (E06-S4 spec section 4.3, E06S4-D5 step 8): the caller is an author of the revision
     * or its agreement's assigned Sale; one entry per reason, in contract order, naming no user.
     */
    @ExceptionHandler(ReviewerNotIndependentException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleNotIndependent(ReviewerNotIndependentException e) {
        List<ValidationError> entries = e.reasons().stream()
                .map(reason -> ValidationError.of("reasons." + reason.name(), REASON_MESSAGE))
                .toList();
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ErrorResponse.of(NOT_INDEPENDENT,
                "The caller may not decide this revision.", entries));
    }

    /**
     * listing-publish US-3 (E06-S11 spec 4.7): a photo command refused by a rule or the photo's state; the reason's name
     * is the code, its message fixed, no entry; with the seconds to wait when the reason has them (E06-S13 spec 4.5).
     */
    @ExceptionHandler(ListingPhotoRefusedException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handlePhotoRefused(ListingPhotoRefusedException e) {
        return photoRefused(e.reason(), List.of());
    }

    /**
     * listing-publish US-3 AC-2, E-7 (E06-S11 spec 4.2 check 14): 422 with one entry per broken rule, in order, its
     * field {@code <property>.<rule>} and a fixed message; never the date, the account or the caption.
     */
    @ExceptionHandler(PhotoDetailsException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handlePhotoDetails(PhotoDetailsException e) {
        return photoRefused(ListingPhotoRefusedException.Reason.PHOTO_DETAILS_REFUSED, e.violations().stream()
                .map(violation -> ValidationError.of(violation.field() + "." + violation.rule(),
                        photoRuleMessage(violation)))
                .toList());
    }

    /** listing-publish E06-S11 spec 4.2 row 10b: the upload key was used on another listing at the same time. */
    @ExceptionHandler(PhotoUploadKeyTakenException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handlePhotoUploadKeyTaken(PhotoUploadKeyTakenException e) {
        return photoRefused(ListingPhotoRefusedException.Reason.IDEMPOTENCY_KEY_REUSED, List.of());
    }

    /** listing-publish E06-S11 spec 4.3 rows 2 to 17: 415 on Content-Type, else 400; one entry naming the field. */
    @ExceptionHandler(PhotoRequestMalformedException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handlePhotoRequestMalformed(
            PhotoRequestMalformedException e) {
        return ResponseEntity
                .status(e.isUnsupportedMediaType() ? HttpStatus.UNSUPPORTED_MEDIA_TYPE : HttpStatus.BAD_REQUEST)
                .body(ErrorResponse.of(ErrorCode.MALFORMED_REQUEST, e.getMessage(),
                        List.of(ValidationError.of(e.getField(), e.getMessage()))));
    }

    /** listing-publish E06-S11 spec 4.3 row 4: a photo announced with more than 20 MiB. */
    @ExceptionHandler(PhotoContentTooLargeException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handlePhotoContentTooLarge(PhotoContentTooLargeException e) {
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
                .body(ErrorResponse.of(ErrorCode.PAYLOAD_TOO_LARGE, e.getMessage(), List.of()));
    }

    /** listing-publish E06-S11 spec 4.2 row 2: the JSON body of a photo create passed 16 KiB while it was read. */
    @ExceptionHandler(PhotoBodyTooLargeException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handlePhotoBodyTooLarge(PhotoBodyTooLargeException e) {
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
                .body(ErrorResponse.of(ErrorCode.PAYLOAD_TOO_LARGE, e.getMessage(), List.of()));
    }

    /** listing-publish E06-S11 spec 4.2 row 15, 4.3 row 15: the uploader's own limit, with the seconds to wait. */
    @ExceptionHandler(PhotoRateLimitedException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handlePhotoRateLimited(PhotoRateLimitedException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(e.getRetryAfterSeconds()))
                .body(ErrorResponse.of(ErrorCode.RATE_LIMITED, e.getMessage(),
                        List.of(ValidationError.of(e.getField(), e.getMessage()))));
    }

    /** listing-publish E06-S11 spec 4.3 row 7: this instance receives as many photos as it takes. */
    @ExceptionHandler(PhotoServerBusyException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handlePhotoServerBusy(PhotoServerBusyException e) {
        return retryLater(ErrorCode.MEDIA_SERVER_BUSY, e.getMessage(), PhotoServerBusyException.RETRY_AFTER_SECONDS);
    }

    /** listing-publish E06-S11 spec 4.3 row 18: the photo waits for its bytes again; the store's error stays out. */
    @ExceptionHandler(PhotoStoreUnavailableException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handlePhotoStoreUnavailable(
            PhotoStoreUnavailableException e) {
        return retryLater(ErrorCode.MEDIA_STORE_UNAVAILABLE, "Photo storage is unavailable. Try again later.",
                STORE_RETRY_AFTER_SECONDS);
    }

    /** listing BR-3 (E06-S2 spec E06S2-D19): another command changed the listing since it was read; read again. */
    @ExceptionHandler(ListingChangedException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleListingChanged(ListingChangedException e) {
        return conflict();
    }

    /** SV-472: a lock the command needs is held by another change; no entry, for the whole request may be sent again. */
    @ExceptionHandler(ChangeInProgressException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleChangeInProgress(ChangeInProgressException e) {
        return retryLater(ErrorCode.CHANGE_IN_PROGRESS, e.getMessage(), e.getRetryAfterSeconds());
    }

    /** A lock or serialization failure is a conflict the caller may retry, never a 500. */
    @ExceptionHandler(ConcurrencyFailureException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleConflict(ConcurrencyFailureException e) {
        return conflict();
    }

    /** A request body that breaks its bean constraints: one entry per field, never its value. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleInvalidBody(MethodArgumentNotValidException e) {
        Set<String> fields = new LinkedHashSet<>();
        for (FieldError error : e.getBindingResult().getFieldErrors()) {
            fields.add(error.getField());
        }
        List<ValidationError> entries = new ArrayList<>();
        fields.forEach(field -> entries.add(ValidationError.of(field, FIELD_MESSAGE)));
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ErrorResponse.of(ErrorCode.VALIDATION_FAILED, "Validation failed.", entries));
    }

    /**
     * listing-search E07-S13 spec E07S13-D5: a request parameter whose value cannot be bound to its type (the public
     * list's {@code page} that is not an integer, or does not fit one) answers 400 with one entry naming the parameter,
     * never the value.
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleParameterType(MethodArgumentTypeMismatchException e) {
        return invalidParameters(List.of(e.getName()));
    }

    /**
     * listing-search E07-S13 spec E07S13-D5: a request parameter that breaks its constraints in the built-in method
     * validation (the public list's {@code page} outside 1 to 50) answers 400 with one entry per such parameter, named as
     * its {@code @RequestParam} names it, never the value.
     */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleParameterConstraint(
            HandlerMethodValidationException e) {
        List<String> names = new ArrayList<>();
        for (ParameterValidationResult result : e.getParameterValidationResults()) {
            names.add(requestParameterName(result.getMethodParameter()));
        }
        return invalidParameters(names);
    }

    /** listing-publish E06-S13 spec 4.2 row 4: an image that a photo does not have; one entry, never the word itself. */
    @ExceptionHandler(PhotoVariantUnknownException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handlePhotoVariantUnknown(PhotoVariantUnknownException e) {
        return invalidParameters(List.of(PhotoVariantUnknownException.FIELD));
    }

    /**
     * listing-detail E07-S2 spec 4.1, 5.4: a report value refused by a domain rule (the description, the contact, the
     * consent or its version) answers as a bean rule does, one entry naming the field, never the value.
     */
    @ExceptionHandler(ListingReportValueException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleReportValue(ListingReportValueException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ErrorResponse.of(ErrorCode.VALIDATION_FAILED,
                "Validation failed.", List.of(ValidationError.of(e.field(), FIELD_MESSAGE))));
    }

    /** A body that cannot be read; no entry, since its text is the caller's. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleUnreadable(HttpMessageNotReadableException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ErrorResponse.of(ErrorCode.MALFORMED_REQUEST, "The request could not be read.", List.of()));
    }

    /**
     * Spring Security exceptions are rethrown so the 401 and 403 keep their own bodies; a Spring MVC error with a client
     * status keeps its status and headers. A client that went away while an image or a JSON answer was sent to it reads
     * no answer and is no error (E06-S13 spec 5.6, SV-285). Anything else, an unknown reason code of E05 included, is a
     * server error whose details stay out of the response; its log line has the exception class and the correlation id
     * only.
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleUnexpected(Exception e) throws Exception {
        if (e instanceof AccessDeniedException || e instanceof AuthenticationException) {
            throw e;
        }
        if (e instanceof org.springframework.web.ErrorResponse springError
                && springError.getStatusCode().is4xxClientError()) {
            return ResponseEntity.status(springError.getStatusCode())
                    .headers(springError.getHeaders())
                    .body(ErrorResponse.of(ErrorCode.MALFORMED_REQUEST, "The request cannot be processed.", List.of()));
        }
        if (isClientDisconnect(e)) {
            log.debug("The client left a listing request: {} (correlationId={})", e.getClass().getName(),
                    CorrelationId.current());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
        log.error("Unexpected error in listing: {} (correlationId={})", e.getClass().getName(), CorrelationId.current());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ErrorResponse.of(ErrorCode.INTERNAL_ERROR, "Unexpected server error.", List.of()));
    }

    /** 400 VALIDATION_FAILED with one entry per parameter name, in order, each once, with the fixed field message. */
    private static ResponseEntity<ErrorResponse<ValidationError>> invalidParameters(List<String> names) {
        List<ValidationError> entries = new ArrayList<>();
        new LinkedHashSet<>(names).forEach(name -> entries.add(ValidationError.of(name, FIELD_MESSAGE)));
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ErrorResponse.of(ErrorCode.VALIDATION_FAILED, "Validation failed.", entries));
    }

    /** The name the parameter's {@code @RequestParam} gives it, else its name in the method. */
    private static String requestParameterName(MethodParameter parameter) {
        RequestParam requestParam = parameter.getParameterAnnotation(RequestParam.class);
        if (requestParam != null && !requestParam.name().isEmpty()) {
            return requestParam.name();
        }
        if (requestParam != null && !requestParam.value().isEmpty()) {
            return requestParam.value();
        }
        return String.valueOf(parameter.getParameterName());
    }

    private static String fieldOf(RevisionViolation violation) {
        if (violation.part() == RevisionPart.FEE_NAME) {
            return "feeName." + violation.feePositionOrNull() + "." + violation.rule().name();
        }
        return lowerCamel(violation.part()) + "." + violation.rule().name();
    }

    /** {@code photoCover} for PHOTO_COVER (listing-publish E06-S11 spec 5.9); a part of one word in lower case. */
    private static String lowerCamel(RevisionPart part) {
        StringBuilder name = new StringBuilder();
        for (String word : part.name().toLowerCase(Locale.ROOT).split("_")) {
            name.append(name.isEmpty() ? word : word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1));
        }
        return name.toString();
    }

    /** One fixed message per submission rule (plan E06S2-P8). */
    private static String ruleMessage(RevisionRule rule) {
        return switch (rule) {
            case REQUIRED -> "Required.";
            case TOO_SHORT -> "Too short.";
            case TOO_LONG -> "Too long.";
            case PHONE_NUMBER -> "Holds what reads as a phone number.";
            case EMAIL -> "Holds an e-mail address.";
            case LINK -> "Holds a link.";
            case SOCIAL_HANDLE -> "Holds a social or chat account.";
            case FORBIDDEN_WORD -> "Holds a word a listing may not use.";
            case NOT_READY -> "Every photo must be ready.";
        };
    }

    /** One fixed message per rule of a photo's details; a caption's rules read as a submission's do. */
    private static String photoRuleMessage(PhotoViolation violation) {
        if (violation.field().equals("caption")) {
            return ruleMessage(RevisionRule.valueOf(violation.rule()));
        }
        return switch (PhotoRule.valueOf(violation.rule())) {
            case IN_FUTURE -> "After today.";
            case TOO_EARLY -> "More than 60 days before today.";
            case NOT_ACTIVE_STAFF -> "Not an active staff account.";
        };
    }

    private static ResponseEntity<ErrorResponse<ValidationError>> photoRefused(
            ListingPhotoRefusedException.Reason reason, List<ValidationError> entries) {
        ResponseEntity.BodyBuilder answer = ResponseEntity.status(reason.status());
        if (reason.retryAfterSecondsOrNull() != null) {
            answer.header(HttpHeaders.RETRY_AFTER, reason.retryAfterSecondsOrNull().toString());
        }
        return answer.body(ErrorResponse.of(reason.name(), reason.message(), entries));
    }

    /** 503 with the seconds after which the same request may be sent again. */
    private static ResponseEntity<ErrorResponse<ValidationError>> retryLater(String code, String message,
                                                                             long retryAfterSeconds) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds))
                .body(ErrorResponse.of(code, message, List.of()));
    }

    private static ResponseEntity<ErrorResponse<ValidationError>> conflict() {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ErrorResponse.of(ErrorCode.CONCURRENT_MODIFICATION, CONFLICT_MESSAGE, List.of()));
    }
}
