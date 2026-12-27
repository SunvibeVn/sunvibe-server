package vn.sunvibe.property.core.presentation.exception;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import vn.sunvibe.shared.constant.error.ErrorCode;
import vn.sunvibe.shared.constant.error.SystemErrorMessage;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.shared.dto.response.error.ValidationError;
import vn.sunvibe.shared.exception.ResourceNotFoundException;
import vn.sunvibe.shared.transaction.ChangeInProgressException;
import vn.sunvibe.property.core.domain.exception.PropertyAlreadyExistsException;
import vn.sunvibe.property.core.application.exception.PropertyServiceException;
import vn.sunvibe.property.core.domain.exception.PropertyValidationException;
import vn.sunvibe.property.core.domain.exception.PropertyAmenityNotFoundException;
import vn.sunvibe.property.core.domain.exception.PropertyOwnerNotFoundException;
import vn.sunvibe.property.core.domain.exception.PropertyRuleNotFoundException;
import vn.sunvibe.property.core.presentation.controller.property.PropertyController;

import java.util.List;

@RestControllerAdvice(basePackageClasses = PropertyController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class PropertyExceptionHandler {

    @ExceptionHandler(PropertyAlreadyExistsException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleDuplicate(PropertyAlreadyExistsException e) {
        return validation(HttpStatus.CONFLICT, "propertyCode", "Property code already exists.");
    }

    @ExceptionHandler(PropertyValidationException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleValidation(PropertyValidationException e) {
        return validation(HttpStatus.BAD_REQUEST, e.getFieldName(), e.getMessage());
    }

    @ExceptionHandler({PropertyAmenityNotFoundException.class, PropertyRuleNotFoundException.class})
    public ResponseEntity<ErrorResponse<ValidationError>> handleUnknownReference(ResourceNotFoundException e) {
        String field = e instanceof PropertyAmenityNotFoundException ? "amenityTypes" : "ruleCategories";
        return validation(HttpStatus.UNPROCESSABLE_ENTITY, field, "Referenced master data was not found.");
    }

    @ExceptionHandler(PropertyOwnerNotFoundException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleUnknownOwner(PropertyOwnerNotFoundException e) {
        return validation(HttpStatus.UNPROCESSABLE_ENTITY, "ownerId", "Referenced owner was not found.");
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleNotFound(ResourceNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ErrorResponse.of(ErrorCode.NOT_FOUND, SystemErrorMessage.RESOURCE_NOT_FOUND, List.of()));
    }

    @ExceptionHandler(ChangeInProgressException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleChangeInProgress(ChangeInProgressException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(e.getRetryAfterSeconds()))
                .body(ErrorResponse.of(ErrorCode.CHANGE_IN_PROGRESS, e.getMessage(), List.of()));
    }

    @ExceptionHandler(PropertyServiceException.class)
    public ResponseEntity<ErrorResponse<ValidationError>> handleUnexpectedPropertyError(PropertyServiceException e) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ErrorResponse.of(ErrorCode.INTERNAL_ERROR, SystemErrorMessage.INTERNAL_ERROR, List.of()));
    }

    private static ResponseEntity<ErrorResponse<ValidationError>> validation(HttpStatus status, String field,
            String message) {
        ValidationError error = ValidationError.builder().field(field).message(message).build();
        return ResponseEntity.status(status)
                .body(ErrorResponse.<ValidationError>builder()
                        .message(SystemErrorMessage.VALIDATION_FAILED)
                        .errors(List.of(error))
                        .build());
    }
}
