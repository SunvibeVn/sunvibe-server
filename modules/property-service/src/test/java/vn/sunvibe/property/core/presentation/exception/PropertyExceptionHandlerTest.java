package vn.sunvibe.property.core.presentation.exception;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.property.core.application.exception.PropertyServiceException;
import vn.sunvibe.property.core.domain.exception.PropertyAlreadyExistsException;
import vn.sunvibe.property.core.domain.exception.PropertyAmenityNotFoundException;
import vn.sunvibe.property.core.domain.exception.PropertyNotFoundException;
import vn.sunvibe.property.core.domain.exception.PropertyOwnerNotFoundException;
import vn.sunvibe.property.core.domain.exception.PropertyRuleNotFoundException;
import vn.sunvibe.property.core.domain.exception.PropertyValidationException;
import vn.sunvibe.property.core.domain.model.property.Property;
import vn.sunvibe.shared.logging.CorrelationId;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The error bodies of the direct create, byte for byte: none of them carries the text of an exception. */
class PropertyExceptionHandlerTest {

    private static final String DETAIL = "property 01J0000000000000000PROPERTY not found";
    private static final String CORRELATION_ID = "01J0000000000000000000TEST";

    private final PropertyExceptionHandler handler = new PropertyExceptionHandler();
    private final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void startRequest() {
        MDC.put(CorrelationId.MDC_KEY, CORRELATION_ID);
    }

    @AfterEach
    void endRequest() {
        MDC.remove(CorrelationId.MDC_KEY);
    }

    @Test
    void handleNotFound_messageWithAnId_answers404WithFixedCode() {
        assertAnswer(404, body("NOT_FOUND", "RESOURCE_NOT_FOUND"),
                handler.handleNotFound(new PropertyNotFoundException(DETAIL)));
    }

    @Test
    void handleUnexpectedPropertyError_messageAndCause_answers500WithFixedCode() {
        assertAnswer(500, body("INTERNAL_ERROR", "INTERNAL_ERROR"), handler.handleUnexpectedPropertyError(
                new PropertyServiceException(DETAIL, new IllegalStateException(DETAIL))));
    }

    /** These answers have had no code since before ADR-010, and keep it so. */
    @Test
    void refusedValue_namesItsFieldAndHasNoCode() {
        assertAnswer(400, validationBody("ownerId", "OwnerId is required."), handler.handleValidation(
                new PropertyValidationException(Property.FieldName.OWNER_ID, "OwnerId is required.")));
        assertAnswer(409, validationBody("propertyCode", "Property code already exists."),
                handler.handleDuplicate(new PropertyAlreadyExistsException(DETAIL)));
        assertAnswer(422, validationBody("amenityTypes", "Referenced master data was not found."),
                handler.handleUnknownReference(new PropertyAmenityNotFoundException(DETAIL)));
        assertAnswer(422, validationBody("ruleCategories", "Referenced master data was not found."),
                handler.handleUnknownReference(new PropertyRuleNotFoundException()));
        assertAnswer(422, validationBody("ownerId", "Referenced owner was not found."),
                handler.handleUnknownOwner(new PropertyOwnerNotFoundException()));
    }

    private void assertAnswer(int status, String body, ResponseEntity<?> answer) {
        assertEquals(status, answer.getStatusCode().value());
        assertEquals(body, json.writeValueAsString(answer.getBody()));
    }

    private static String body(String code, String message) {
        return "{\"code\":\"" + code + "\",\"message\":\"" + message + "\",\"errors\":[],\"correlationId\":\""
                + CORRELATION_ID + "\"}";
    }

    private static String validationBody(String field, String message) {
        return "{\"message\":\"Validation failed.\",\"errors\":[{\"field\":\"" + field + "\",\"message\":\"" + message
                + "\"}]}";
    }
}
