package vn.sunvibe.config;

import jakarta.mail.AuthenticationFailedException;
import lombok.extern.log4j.Log4j2;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import tools.jackson.core.JacksonException;
import vn.sunvibe.shared.constant.error.ErrorCode;
import vn.sunvibe.shared.constant.error.SystemErrorMessage;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.shared.dto.response.error.ValidationError;
import vn.sunvibe.shared.exception.ApiErrorSupport;
import vn.sunvibe.shared.exception.ApplicationException;
import vn.sunvibe.shared.exception.BaseBusinessException;
import vn.sunvibe.shared.exception.ValidationException;
import vn.sunvibe.shared.logging.CorrelationId;

import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@RestControllerAdvice
@Log4j2
public class GlobalServerExceptionHandler {

    /**
     * The 403 of {@code @PreAuthorize} and class-level role rules, also when a module handler rethrows it: the same
     * ADR-010 envelope as the security chain's 403 (survey-media spec A-13, plan PD-2; SV-030), without the request
     * path or the exception message; a media content path also closes the connection.
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<vn.sunvibe.shared.dto.response.error.ErrorResponse<Object>> handleAccessDenied(
            AccessDeniedException e, jakarta.servlet.http.HttpServletRequest request) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.FORBIDDEN);
        if (vn.sunvibe.shared.web.MediaContentPaths.isContentPath(request.getRequestURI())) {
            response.header(org.springframework.http.HttpHeaders.CONNECTION, "close");
        }
        return response.body(vn.sunvibe.shared.dto.response.error.ErrorResponse.of(
                vn.sunvibe.shared.constant.error.ErrorCode.FORBIDDEN,
                "You do not have permission to access this resource.", java.util.List.of()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleMalformedRequest(HttpMessageNotReadableException e) {
        return answer(HttpStatus.BAD_REQUEST, ErrorCode.MALFORMED_REQUEST, SystemErrorMessage.BAD_REQUEST);
    }

    // Handling unknown system errors (500). An error Spring raises with a client status of its own (no route 404,
    // wrong method 405, body type 415, missing parameter 400, ...) keeps that status and its headers (Allow, Accept):
    // it is the caller's mistake, not a server failure
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleGlobalException(Exception e,
            jakarta.servlet.http.HttpServletRequest request) {
        if (e instanceof org.springframework.web.ErrorResponse springError
                && springError.getStatusCode().is4xxClientError()) {
            int status = springError.getStatusCode().value();
            // 404 is mostly scanners and typos: kept out of the warning log
            if (status == HttpStatus.NOT_FOUND.value()) {
                log.debug("Request refused by the framework: {} ({})", e.getClass().getSimpleName(), status);
            } else {
                log.warn("Request refused by the framework: {} ({})", e.getClass().getSimpleName(), status);
            }
            ResponseEntity.BodyBuilder response = ResponseEntity.status(status).headers(springError.getHeaders());
            // survey-media spec A-13: a 404 on a media content path closes the connection (no body is drained)
            if (status == HttpStatus.NOT_FOUND.value()
                    && vn.sunvibe.shared.web.MediaContentPaths.isContentPath(request.getRequestURI())) {
                response.header(org.springframework.http.HttpHeaders.CONNECTION, "close");
            }
            return response.body(ErrorResponse.of(clientErrorCode(status), clientErrorMessage(status), List.of()));
        }
        if (ApiErrorSupport.isClientDisconnect(e)) {
            // SV-285: nobody reads the answer, so no body and no ERROR
            log.debug("Client abandoned the request: {} (correlationId={})", e.getClass().getName(),
                    CorrelationId.current());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
        if (ApiErrorSupport.anyInChain(e, GlobalServerExceptionHandler::quotesRequestData)) {
            log.error("Unexpected error: {} (causes={}, correlationId={})", e.getClass().getName(), causeClasses(e),
                    CorrelationId.current());
        } else {
            log.error("Unexpected error: {} (correlationId={})", e.getClass().getName(), CorrelationId.current(), e);
        }

        return answer(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.INTERNAL_ERROR, SystemErrorMessage.INTERNAL_ERROR);
    }

    // Handling business logic errors (e.g., BusinessException). The ApplicationException, AuthenticationFailedException
    // and BaseBusinessException handlers answer with a fixed message code and log only the exception classes: the text
    // of an exception or of its cause can name a user, a phone number or a SQL detail
    @ExceptionHandler(ApplicationException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleBusinessException(ApplicationException e) {
        log.error("Business logic violation: {}", exceptionClasses(e));

        return answer(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.INTERNAL_ERROR, SystemErrorMessage.INTERNAL_ERROR);
    }

    @ExceptionHandler(AuthenticationFailedException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleInternalAuthException(AuthenticationFailedException e) {
        log.error("Authentication service error: {}", exceptionClasses(e));

        return answer(HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHORIZED, SystemErrorMessage.UNAUTHORIZED);
    }

    // Handling Validate dto data (400)
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleValidationException(MethodArgumentNotValidException e) {

        // Get validation error list
        List<ValidationError> errors = e.getBindingResult().getFieldErrors().stream().map(error -> ValidationError.builder().field(error.getField()).message(error.getDefaultMessage()).build()).toList();

        // Build error response to return to client
        ErrorResponse<ValidationError> errorResponse = ErrorResponse.<ValidationError>builder().message(SystemErrorMessage.VALIDATION_FAILED).errors(errors).build();

        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(errorResponse);
    }

    @ExceptionHandler(ValidationException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleBusinessErrors(ValidationException ex) {
        List<ValidationError> errors = List.of(new ValidationError(ex.getFieldName(), ex.getMessage()));

        return ResponseEntity.status(HttpStatus.CONFLICT).body(ErrorResponse.<ValidationError>builder().message(SystemErrorMessage.VALIDATION_FAILED).errors(errors).build());
    }

    // Handling user not found exception
    @ExceptionHandler(value = BaseBusinessException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleUserNotFoundException(BaseBusinessException e) {

        log.warn("Business exception answered 404: {}", exceptionClasses(e));

        return answer(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, SystemErrorMessage.RESOURCE_NOT_FOUND);
    }

    /**
     * Database, JSON and validation errors may quote request data in their message, and a stack trace prints the
     * messages of the whole chain. The module handlers have their own list, by what their endpoints can raise.
     */
    private static boolean quotesRequestData(Throwable e) {
        return e instanceof DataAccessException || e instanceof SQLException || e instanceof JacksonException
                || e instanceof jakarta.validation.ValidationException;
    }

    /** The classes of the causes, outermost first and at most 20, without their messages. */
    private static String causeClasses(Throwable e) {
        return Stream.iterate(e.getCause(), Objects::nonNull, Throwable::getCause).limit(20)
                .map(cause -> cause.getClass().getName()).collect(Collectors.joining(" <- "));
    }

    /** The class of an exception and of its cause, without their messages (no PII in logs). */
    private static String exceptionClasses(Throwable e) {
        Throwable cause = e.getCause();
        return cause == null ? e.getClass().getSimpleName()
                : e.getClass().getSimpleName() + " caused by " + cause.getClass().getSimpleName();
    }

    /** The ADR-010 envelope. The message stays the text these answers had while their code was a number (SV-431). */
    private static ResponseEntity<ErrorResponse<ValidationError>> answer(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(ErrorResponse.of(code, message, List.of()));
    }

    /** The code of a framework client error, the one {@link ContainerErrorController} gives the same status. */
    private static String clientErrorCode(int status) {
        return switch (HttpStatus.resolve(status)) {
            case UNAUTHORIZED -> ErrorCode.UNAUTHORIZED;
            case FORBIDDEN -> ErrorCode.FORBIDDEN;
            case NOT_FOUND -> ErrorCode.NOT_FOUND;
            case METHOD_NOT_ALLOWED -> ErrorCode.METHOD_NOT_ALLOWED;
            case CONTENT_TOO_LARGE -> ErrorCode.PAYLOAD_TOO_LARGE;
            case TOO_MANY_REQUESTS -> ErrorCode.RATE_LIMITED;
            case null, default -> ErrorCode.MALFORMED_REQUEST;
        };
    }

    /** The message of a framework client error: the existing texts for 404 and 400, else the status name. */
    private static String clientErrorMessage(int status) {
        if (status == HttpStatus.NOT_FOUND.value()) {
            return SystemErrorMessage.RESOURCE_NOT_FOUND;
        }
        HttpStatus known = HttpStatus.resolve(status);
        if (status == HttpStatus.BAD_REQUEST.value() || known == null) {
            return SystemErrorMessage.BAD_REQUEST;
        }
        return known.name();
    }
}
