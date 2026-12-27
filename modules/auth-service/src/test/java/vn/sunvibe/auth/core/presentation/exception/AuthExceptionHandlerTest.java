package vn.sunvibe.auth.core.presentation.exception;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.auth.core.application.exception.role.InactiveAccountException;
import vn.sunvibe.auth.core.application.exception.role.RoleNotGrantableException;
import vn.sunvibe.auth.core.domain.exception.user.UserNotFoundException;
import vn.sunvibe.shared.logging.CorrelationId;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The 404 of the role admin API has a fixed message: a lookup by username or email puts the phone number or the
 * address in the exception message, which must never reach the caller (.claude/rules/security.md).
 */
class AuthExceptionHandlerTest {

    private static final String CORRELATION_ID = "01J0000000000000000000TEST";

    private final AuthExceptionHandler handler = new AuthExceptionHandler();

    @BeforeEach
    void startRequest() {
        MDC.put(CorrelationId.MDC_KEY, CORRELATION_ID);
    }

    @AfterEach
    void endRequest() {
        MDC.remove(CorrelationId.MDC_KEY);
    }

    @Test
    void handleUserNotFound_messageWithPhoneNumber_answers404WithFixedMessage() {
        assertAnswer(404, "{\"code\":\"NOT_FOUND\",\"message\":\"User not found.\",\"errors\":[],\"correlationId\":\""
                + CORRELATION_ID + "\"}",
                handler.handleUserNotFound(new UserNotFoundException("User with username 0901234567 not found.")));
    }

    /** The two refusals of the role admin API have had no code since before ADR-010, and keep it so. */
    @Test
    void refusedRoleChange_namesItsFieldAndHasNoCode() {
        assertAnswer(400, "{\"message\":\"Validation failed.\",\"errors\":[{\"field\":\"role\","
                + "\"message\":\"This role cannot be granted or revoked.\"}]}",
                handler.handleRoleNotGrantable(new RoleNotGrantableException()));
        assertAnswer(422, "{\"message\":\"Validation failed.\",\"errors\":[{\"field\":\"userId\","
                + "\"message\":\"The account is not active.\"}]}",
                handler.handleInactiveAccount(new InactiveAccountException()));
    }

    private static void assertAnswer(int status, String body, ResponseEntity<?> answer) {
        assertEquals(status, answer.getStatusCode().value());
        assertEquals(body, JsonMapper.builder().build().writeValueAsString(answer.getBody()));
    }
}
