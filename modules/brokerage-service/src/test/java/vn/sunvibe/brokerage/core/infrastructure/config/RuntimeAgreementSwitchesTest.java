package vn.sunvibe.brokerage.core.infrastructure.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.StandardEnvironment;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The switch of the landlord's online answers and its profile guard (brokerage-agreement BR-10, US-2 AC-2, E-19; E05-S11
 * spec S11-D16 item 2, OP-4): open only when its property is true and the active-profile set is non-empty and entirely
 * inside {dev, test, lan}, the rule of survey-media's MediaProfileGuard. The environment holds no system property or
 * environment variable source, so a profile set on the machine running the tests does not change the result.
 */
class RuntimeAgreementSwitchesTest {

    @Test
    void ownerOnlineAnswers_devTestOrDevLan_open() {
        for (List<String> profiles : List.of(List.of("dev"), List.of("test"), List.of("dev", "lan"))) {
            assertTrue(switches(true, true, profiles).ownerOnlineAnswersEnabled(), profiles.toString());
        }
    }

    @Test
    void ownerOnlineAnswers_prodOrMixedOrNoProfile_closed() {
        for (List<String> profiles : List.of(List.of("prod"), List.of("dev", "prod"), List.of("lan", "prod"),
                List.of("test", "staging"), List.<String>of())) {
            assertFalse(switches(true, true, profiles).ownerOnlineAnswersEnabled(), profiles.toString());
        }
    }

    @Test
    void ownerOnlineAnswers_propertyFalse_closed() {
        assertFalse(switches(true, false, List.of("dev")).ownerOnlineAnswersEnabled());
    }

    @Test
    void ownerSending_argument_answeredAsGiven() {
        assertTrue(switches(true, false, List.of("prod")).ownerSendingEnabled());
        assertFalse(switches(false, true, List.of("dev")).ownerSendingEnabled());
        assertTrue(switches(false, true, List.of("dev")).ownerOnlineAnswersEnabled());
    }

    // ==================== E05-S9b: the fee-name check (brokerage-agreement BR-8, E-16; spec S9b-D12, SW-1) ====================

    /** The default is the one the constructor's own placeholder names, read in an environment without the key. */
    @Test
    void feeNameCheck_propertyAbsent_on() {
        StandardEnvironment environment = environment(List.of("dev"));
        String placeholder = Arrays.stream(RuntimeAgreementSwitches.class.getConstructors()[0].getParameters())
                .map(parameter -> parameter.getAnnotation(Value.class))
                .filter(value -> value != null && value.value().contains("app.brokerage.fee-name-check.enabled"))
                .map(Value::value).findFirst().orElseThrow();

        assertEquals("true", environment.resolveRequiredPlaceholders(placeholder));
        assertTrue(new RuntimeAgreementSwitches(true, true, Boolean.parseBoolean(
                environment.resolveRequiredPlaceholders(placeholder)), environment).feeNameCheckEnabled());
    }

    @Test
    void feeNameCheck_falseOutsideDevTestLan_on() {
        for (List<String> profiles : List.of(List.of("prod"), List.of("dev", "prod"), List.of("lan", "prod"),
                List.<String>of())) {
            assertTrue(feeNameCheck(false, profiles), profiles.toString());
        }
    }

    @Test
    void feeNameCheck_falseInsideDevTestLan_off() {
        for (List<String> profiles : List.of(List.of("dev"), List.of("test"), List.of("lan"), List.of("dev", "lan"))) {
            assertFalse(feeNameCheck(false, profiles), profiles.toString());
            assertTrue(feeNameCheck(true, profiles), profiles.toString());
        }
    }

    private static boolean feeNameCheck(boolean property, List<String> profiles) {
        return new RuntimeAgreementSwitches(true, true, property, environment(profiles)).feeNameCheckEnabled();
    }

    private static StandardEnvironment environment(List<String> profiles) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.setActiveProfiles(profiles.toArray(String[]::new));
        return environment;
    }

    private static RuntimeAgreementSwitches switches(boolean ownerSending, boolean ownerOnlineAnswers,
                                                     List<String> profiles) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.setActiveProfiles(profiles.toArray(String[]::new));
        return new RuntimeAgreementSwitches(ownerSending, ownerOnlineAnswers, true, environment);
    }
}
