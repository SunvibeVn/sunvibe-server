package vn.sunvibe.property.core.presentation.controller.property;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.sunvibe.property.core.application.command.PropertyCreateCommand;
import vn.sunvibe.property.core.application.service.PropertyCreateService;
import vn.sunvibe.property.core.application.shared.external.user.UserDirectoryPort;
import vn.sunvibe.property.core.domain.exception.PropertyValidationException;
import vn.sunvibe.property.core.domain.model.property.Property;
import vn.sunvibe.property.core.presentation.converter.PropertyCreateRequestConverter;
import vn.sunvibe.property.core.presentation.converter.PropertyCreateResponseConverter;
import vn.sunvibe.property.core.presentation.dto.request.PropertyCreateRequest;
import vn.sunvibe.shared.security.AuthenticatedUser;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * SV-103 (CORE-06): what the client typed does not reach the log. A title can hold a phone number, and a line break in
 * it forges a log line; a refused code is the client's text too.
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
        UserDirectoryPort anyOwner = (UserDirectoryPort) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {UserDirectoryPort.class}, (proxy, method, args) -> true);
        PropertyCreateService service = new PropertyCreateService(null, null, null, anyOwner, null, null);

        assertThrows(PropertyValidationException.class, () -> service.execute(command));

        assertNothingTyped();
    }

    private void assertNothingTyped() {
        for (ILoggingEvent event : logs.list) {
            String line = event.getFormattedMessage();
            assertFalse(line.contains("0905123456") || line.contains("forged"), line);
            assertNull(event.getThrowableProxy());
        }
    }

    private static PropertyCreateRequest request() {
        return new PropertyCreateRequest(CODE, TITLE, null, "1 Bach Dang", "Thach Thang", "Hai Chau", null, null, null,
                "STUDIO", 1, 1, 35.0, new BigDecimal("5000000"), new BigDecimal("5000000"), 6,
                "01OWNER0000000000000000000", List.of(),
                List.of(), List.of());
    }
}
