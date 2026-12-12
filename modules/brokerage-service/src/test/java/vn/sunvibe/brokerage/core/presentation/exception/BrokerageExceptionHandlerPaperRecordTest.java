package vn.sunvibe.brokerage.core.presentation.exception;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.shared.dto.response.error.ValidationError;
import vn.sunvibe.shared.logging.CorrelationId;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The refusals of the paper record and of the activation on the paper (brokerage-agreement E05-S11 spec 4.9; ADR-010):
 * each with its status, its stable code, its fixed message and its entries, which name an item or a field, never a
 * value.
 */
class BrokerageExceptionHandlerPaperRecordTest {

    private static final String CORRELATION_ID = "01J0000000000000000000TEST";

    private final BrokerageExceptionHandler handler = new BrokerageExceptionHandler();

    @BeforeEach
    void setUp() {
        MDC.put(CorrelationId.MDC_KEY, CORRELATION_ID);
    }

    @AfterEach
    void tearDown() {
        MDC.remove(CorrelationId.MDC_KEY);
    }

    @Test
    void refused_paperReasons_statusCodeAndEntries() {
        assertBody(handler.handleRefused(AgreementRefusedException.notAwaitingPaperRecord(List.of(1, 0))),
                HttpStatus.CONFLICT, "AGREEMENT_NOT_AWAITING_PAPER_RECORD",
                "This version is not waiting for its signed agreement.",
                List.of(ValidationError.of("versions[0]", "This version cannot be recorded now."),
                        ValidationError.of("versions[1]", "This version cannot be recorded now.")));
        assertBody(handler.handleRefused(AgreementRefusedException.notAwaitingPaperRecord(List.of())),
                HttpStatus.CONFLICT, "AGREEMENT_NOT_AWAITING_PAPER_RECORD",
                "This version is not waiting for its signed agreement.", List.of());
        assertBody(handler.handleRefused(AgreementRefusedException.paperOwnersDiffer()), HttpStatus.CONFLICT,
                "AGREEMENT_PAPER_OWNERS_DIFFER", "These versions are not for the same owner.", List.of());
        assertBody(handler.handleRefused(AgreementRefusedException.paperRecordRequired()), HttpStatus.CONFLICT,
                "AGREEMENT_PAPER_RECORD_REQUIRED", "This version has no recorded signed agreement.", List.of());
        assertBody(handler.handleRefused(AgreementRefusedException.staleItems(List.of(1))), HttpStatus.CONFLICT,
                "CONCURRENT_MODIFICATION", "Something changed at the same time. Try again.",
                List.of(ValidationError.of("versions[1].expectedDataVersion", "This value is out of date.")));
        assertBody(handler.handleRefused(AgreementRefusedException.invalidFields(List.of("documentNumber", "signedOn",
                        "sunvibeSignatoryName"))), HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed.",
                List.of(ValidationError.of("documentNumber", "This value is not accepted."),
                        ValidationError.of("signedOn", "This value is not accepted."),
                        ValidationError.of("sunvibeSignatoryName", "This value is not accepted.")));
    }

    private static void assertBody(ResponseEntity<ErrorResponse<ValidationError>> response, HttpStatus status,
                                   String code, String message, List<ValidationError> errors) {
        assertEquals(status, response.getStatusCode(), code);
        assertEquals(code, response.getBody().code());
        assertEquals(message, response.getBody().message());
        assertEquals(errors, response.getBody().errors(), code);
        assertEquals(CORRELATION_ID, response.getBody().correlationId());
    }
}
