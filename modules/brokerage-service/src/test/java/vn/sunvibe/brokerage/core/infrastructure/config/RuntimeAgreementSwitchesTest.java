package vn.sunvibe.brokerage.core.infrastructure.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.util.List;
import java.util.Map;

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

    /**
     * E05-S9a spec S9a-D12, SW-1 (brokerage-agreement E-16, D9-20): the fee-name check is on with its property absent and
     * under every profile set that is not entirely inside {dev, test, lan}, whatever the property says; off only when the
     * property is false and every active profile is dev, test or lan.
     */
    @Test
    void feeNameCheck_propertyAndProfiles_offOnlyWhenFalseInsideDevTestLan() {
        for (List<String> profiles : List.of(List.of("dev"), List.of("test"), List.of("prod"), List.<String>of())) {
            assertTrue(feeNameCheck(null, profiles), "property absent " + profiles);
        }
        for (List<String> profiles : List.of(List.of("prod"), List.of("dev", "prod"), List.of("lan", "prod"),
                List.<String>of())) {
            assertTrue(feeNameCheck("false", profiles), "false " + profiles);
        }
        for (List<String> profiles : List.of(List.of("dev"), List.of("test"), List.of("lan"), List.of("dev", "lan"),
                List.of("dev", "test", "lan"))) {
            assertFalse(feeNameCheck("false", profiles), "false " + profiles);
            assertTrue(feeNameCheck("true", profiles), "true " + profiles);
        }
    }

    private static RuntimeAgreementSwitches switches(boolean ownerSending, boolean ownerOnlineAnswers,
                                                     List<String> profiles) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.setActiveProfiles(profiles.toArray(String[]::new));
        return new RuntimeAgreementSwitches(ownerSending, ownerOnlineAnswers, true, environment);
    }

    /**
     * The fee-name check as Spring builds it: the constructor's own placeholder (key and default) resolved against an
     * environment that holds the given property, or none, and nothing from the machine running the tests.
     */
    private static boolean feeNameCheck(String propertyOrNull, List<String> profiles) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        if (propertyOrNull != null) {
            environment.getPropertySources().addFirst(new MapPropertySource("feeNameCheck",
                    Map.of("app.brokerage.fee-name-check.enabled", propertyOrNull)));
        }
        environment.setActiveProfiles(profiles.toArray(String[]::new));
        String placeholder = RuntimeAgreementSwitches.class.getConstructors()[0].getParameters()[2]
                .getAnnotation(Value.class).value();
        boolean property = Boolean.parseBoolean(environment.resolveRequiredPlaceholders(placeholder));
        return new RuntimeAgreementSwitches(false, false, property, environment).feeNameCheckEnabled();
    }
}
