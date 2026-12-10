package vn.sunvibe.brokerage.core.infrastructure.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.StandardEnvironment;

import java.util.List;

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

    private static RuntimeAgreementSwitches switches(boolean ownerSending, boolean ownerOnlineAnswers,
                                                     List<String> profiles) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.setActiveProfiles(profiles.toArray(String[]::new));
        return new RuntimeAgreementSwitches(ownerSending, ownerOnlineAnswers, environment);
    }
}
