package vn.sunvibe.property.core.infrastructure.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.StringUtils;
import vn.sunvibe.property.core.application.shared.PaperPathSwitch;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The switch of the paper path as an environment sets it (property-create paper-owner spec 4.8, 13.1). */
class RuntimePaperPathSwitchTest {

    private static final String PAPER = "app.property.intake.paper-path.enabled";
    private static final String INTAKE = "app.property.intake.enabled";

    private final Logger logger = (Logger) LoggerFactory.getLogger(RuntimePaperPathSwitch.class);
    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();

    @BeforeEach
    void listen() {
        lines.start();
        logger.addAppender(lines);
    }

    @AfterEach
    void stopListening() {
        logger.detachAppender(lines);
    }

    /** Starts a context with these profiles and properties and reads the switch. */
    private static boolean on(String profiles, String... properties) {
        Map<String, Object> values = new HashMap<>();
        for (String property : properties) {
            values.put(property.substring(0, property.indexOf('=')), property.substring(property.indexOf('=') + 1));
        }
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().setActiveProfiles(StringUtils.commaDelimitedListToStringArray(profiles));
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", values));
            context.register(RuntimePaperPathSwitch.class);
            context.refresh();
            return context.getBean(PaperPathSwitch.class).on();
        }
    }

    @Test
    void paperPath_unset_isOff() {
        assertFalse(on("test"));
        assertFalse(on("test", INTAKE + "=true"));
        assertEquals(List.of(), lines.list, "a switch that nobody asked for is no news");
    }

    @Test
    void intakeOff_paperOn_startsAndReadsOff() {
        assertFalse(on("dev", PAPER + "=true"));
        assertFalse(on("dev", PAPER + "=true", INTAKE + "=false"));
    }

    /** The environment that sets both turns it on, and no other one. */
    @Test
    void on_anyProfile_followsTheTwoSettings() {
        for (String profiles : List.of("", "prod", "staging-local", "dev", "lan")) {
            for (boolean paper : new boolean[] {true, false}) {
                for (boolean intake : new boolean[] {true, false}) {
                    assertEquals(paper && intake, on(profiles, PAPER + "=" + paper, INTAKE + "=" + intake),
                            "profiles: " + profiles + ", paper path: " + paper + ", intake: " + intake);
                }
            }
        }
    }

    @Test
    void askedButOff_oneWarning() {
        on("dev", PAPER + "=true");
        assertWarnedOnce(INTAKE);

        on("dev", PAPER + "=true", INTAKE + "=true");
        assertEquals(List.of(), lines.list, "on as asked");
    }

    private void assertWarnedOnce(String reason) {
        assertEquals(1, lines.list.size(), lines.list.toString());
        ILoggingEvent line = lines.list.getFirst();
        assertEquals(Level.WARN, line.getLevel());
        assertTrue(line.getFormattedMessage().contains(PAPER), line.getFormattedMessage());
        assertTrue(line.getFormattedMessage().contains(reason), line.getFormattedMessage());
        lines.list.clear();
    }
}
