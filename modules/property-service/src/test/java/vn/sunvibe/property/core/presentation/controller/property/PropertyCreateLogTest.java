package vn.sunvibe.property.core.presentation.controller.property;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.sunvibe.property.core.application.command.PropertyCreateCommand;
import vn.sunvibe.property.core.application.exception.PropertyServiceException;
import vn.sunvibe.property.core.application.service.PropertyCreateService;
import vn.sunvibe.property.core.application.shared.external.user.UserDirectoryPort;
import vn.sunvibe.property.core.domain.exception.PropertyAlreadyExistsException;
import vn.sunvibe.property.core.domain.exception.PropertyValidationException;
import vn.sunvibe.property.core.domain.model.property.Property;
import vn.sunvibe.property.core.domain.model.property.vo.PropertyCode;
import vn.sunvibe.property.core.presentation.converter.PropertyCreateRequestConverter;
import vn.sunvibe.property.core.presentation.converter.PropertyCreateResponseConverter;
import vn.sunvibe.property.core.presentation.dto.request.PropertyCreateRequest;
import vn.sunvibe.property.core.presentation.dto.response.PropertyCreateResponse;
import vn.sunvibe.property.core.testsupport.InMemoryPropertyDomainRepository;
import vn.sunvibe.property.core.testsupport.NoLockWaits;
import vn.sunvibe.shared.security.AuthenticatedUser;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SV-103 (CORE-06): what the client typed does not reach the log. A title can hold a phone number, and a line break in
 * it forges a log line; a refused code is the client's text too. SV-270: neither does an unexpected error whose message
 * quotes the row, while any other one keeps its stack trace.
 */
class PropertyCreateLogTest {

    private static final String TITLE = "Call 0905123456\n2026-12-22 ERROR forged line";
    private static final String CODE = "0905123456\nforged";

    private final Logger logger = (Logger) LoggerFactory.getLogger("vn.sunvibe.property");
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Level levelBefore;

    @BeforeEach
    void setUp() {
        levelBefore = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        logs.start();
        logger.addAppender(logs);
        AuthenticatedUser caller = () -> "01CALLER000000000000000000";
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(caller, null, "ROLE_SALE"));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        logger.detachAppender(logs);
        logger.setLevel(levelBefore);
    }

    @Test
    void controller_createRequest_logsNoTextOfTheClient() {
        PropertyController controller = new PropertyController(command -> {
            throw new PropertyValidationException(Property.FieldName.PROPERTY_CODE, "Refused.");
        }, id -> null, new PropertyCreateRequestConverter(), new PropertyCreateResponseConverter());

        assertThrows(PropertyValidationException.class, () -> controller.createProperty(request()));

        assertNothingTyped();
    }

    @Test
    void service_refusedCode_logsNoTextOfTheClient() {
        PropertyCreateCommand command = new PropertyCreateRequestConverter().toCommand(request(),
                "01CALLER000000000000000000");
        PropertyCreateService service = new PropertyCreateService(NoLockWaits.transaction(), new NoLockWaits(),
                null, null, null, anyOwner(), null, null);

        assertThrows(PropertyValidationException.class, () -> service.execute(command));

        assertNothingTyped();
    }

    /** PostgreSQL quotes the whole row of a refused constraint; a stack trace prints causes and suppressed errors too. */
    static Stream<RuntimeException> errorsThatQuoteTheRow() {
        SQLException quoting = new SQLException("ERROR: new row violates check constraint\n  Detail: Failing row contains ("
                + TITLE + ")", "23514");
        RuntimeException suppressing = new IllegalStateException("The transaction could not be closed.");
        suppressing.addSuppressed(quoting);
        return Stream.of(new DataIntegrityViolationException("could not execute statement [" + TITLE + "]", quoting),
                new IllegalStateException("Saving failed.", quoting), suppressing);
    }

    @ParameterizedTest
    @MethodSource("errorsThatQuoteTheRow")
    void service_unexpectedErrorThatQuotesTheRow_logsClassNamesOnly(RuntimeException failure) {
        PropertyServiceException thrown = assertThrows(PropertyServiceException.class,
                () -> failingWith(failure).execute(validCommand()));

        assertNull(thrown.getCause(), "Spring logs the thrown error with its causes when the rollback fails too");
        assertNothingTyped();
        assertEquals(1, errors().size());
        String line = errors().get(0).getFormattedMessage();
        assertTrue(line.contains(failure.getClass().getName()), line);
        assertTrue(failure.getCause() == null || line.contains("causes=" + SQLException.class.getName()), line);
    }

    @Test
    void service_unexpectedErrorWithoutRequestText_keepsItsStackTrace() {
        assertThrows(PropertyServiceException.class,
                () -> failingWith(new IllegalStateException("No connection.")).execute(validCommand()));

        assertEquals(1, errors().size());
        assertNotNull(errors().get(0).getThrowableProxy());
    }

    /** A wait that ended, or the time of the command, is no unexpected error: the command transaction answers it (SV-472). */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void service_outOfTime_passesTheFailureOn_andLogsNoError(boolean wait) {
        RuntimeException failure = new IllegalStateException(TITLE);
        PropertyCreateService service = failingWith(failure, new NoLockWaits() {
            @Override
            public boolean isWaitEnded(RuntimeException asked) {
                return wait && asked == failure;
            }

            @Override
            public boolean isBoundReached(RuntimeException asked, Duration ran) {
                return !wait && asked == failure;
            }
        });

        assertSame(failure, assertThrows(IllegalStateException.class, () -> service.execute(validCommand())));

        assertEquals(0, errors().size());
        assertNothingTyped();
    }

    /** Spring logs the thrown error when the rollback fails too, so its message says nothing the client sent. */
    @Test
    void service_takenCode_theErrorDoesNotQuoteTheCode() {
        PropertyCreateService service = new PropertyCreateService(NoLockWaits.transaction(), new NoLockWaits(),
                new InMemoryPropertyDomainRepository() {
            @Override
            public boolean existsByCode(PropertyCode code) {
                return true;
            }
        }, null, null, anyOwner(), null, null);

        PropertyAlreadyExistsException thrown = assertThrows(PropertyAlreadyExistsException.class,
                () -> service.execute(validCommand()));

        assertEquals("Property code already exists.", thrown.getMessage());
    }

    /** Spring MVC prints the body it read, and the one it writes, at DEBUG. */
    @Test
    void requestAndCommand_toString_holdNoTextOfTheClient() {
        PropertyCreateRequest.PropertyImageRequest image = new PropertyCreateRequest.PropertyImageRequest(
                "https://example.test/0905123456.jpg", "0905123456", TITLE, true, 0);
        PropertyCreateRequest typed = new PropertyCreateRequest(CODE, TITLE, TITLE, TITLE, TITLE, TITLE, TITLE, TITLE,
                16.0544, 108.2022, "STUDIO", 1, 1, 35.0, new BigDecimal("5000000"), new BigDecimal("5000000"), 6, TITLE,
                List.of(), List.of(), List.of(image));
        PropertyCreateCommand command = new PropertyCreateRequestConverter().toCommand(typed,
                "01CALLER000000000000000000");

        assertEquals("PropertyCreateRequest[hidden]", typed.toString());
        assertEquals("PropertyImageRequest[hidden]", image.toString());
        assertEquals("PropertyCreateCommand[by 01CALLER000000000000000000]", command.toString());
        assertEquals("ImageData[hidden]", command.images().get(0).toString());
    }

    @Test
    void response_toString_namesTheIdOnly() {
        PropertyCreateResponse response = new PropertyCreateResponse("01PROPERTY0000000000000000", CODE, TITLE, TITLE,
                TITLE, TITLE, TITLE, TITLE, TITLE, "STUDIO", 1, 1, 35.0, new BigDecimal("5000000"),
                new BigDecimal("5000000"), 6, "DRAFT", TITLE, null, "01CALLER000000000000000000", 0, 0, 0, "Created");

        assertEquals("PropertyCreateResponse[01PROPERTY0000000000000000]", response.toString());
    }

    private List<ILoggingEvent> errors() {
        return logs.list.stream().filter(event -> event.getLevel() == Level.ERROR).toList();
    }

    private static PropertyCreateService failingWith(RuntimeException failure) {
        return failingWith(failure, new NoLockWaits());
    }

    private static PropertyCreateService failingWith(RuntimeException failure, LockWaitPort lockWaits) {
        return new PropertyCreateService(NoLockWaits.transaction(), lockWaits,
                new InMemoryPropertyDomainRepository() {
            @Override
            public void save(Property property) {
                throw failure;
            }
        }, null, null, anyOwner(), null, null);
    }

    private static UserDirectoryPort anyOwner() {
        return (UserDirectoryPort) Proxy.newProxyInstance(PropertyCreateLogTest.class.getClassLoader(),
                new Class<?>[] {UserDirectoryPort.class}, (proxy, method, args) -> true);
    }

    private static PropertyCreateCommand validCommand() {
        return new PropertyCreateRequestConverter().toCommand(request("DA-APT-001"), "01CALLER000000000000000000");
    }

    private void assertNothingTyped() {
        for (ILoggingEvent event : logs.list) {
            String line = event.getFormattedMessage();
            assertFalse(line.contains("0905123456") || line.contains("forged"), line);
            assertNull(event.getThrowableProxy());
        }
    }

    private static PropertyCreateRequest request() {
        return request(CODE);
    }

    private static PropertyCreateRequest request(String code) {
        return new PropertyCreateRequest(code, TITLE, null, "1 Bach Dang", "Thach Thang", "Hai Chau", null, null, null,
                "STUDIO", 1, 1, 35.0, new BigDecimal("5000000"), new BigDecimal("5000000"), 6,
                "01OWNER0000000000000000000", List.of(),
                List.of(), List.of());
    }
}
