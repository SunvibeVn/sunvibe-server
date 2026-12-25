package vn.sunvibe.property.core.infrastructure.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.PaperPathSwitch;

import java.util.Arrays;
import java.util.Set;

/**
 * The switch of the paper path as configured (property-create paper-owner spec 4.8), decided once at the start: off unless an
 * environment turns it on beside the intake. In this release the paper path is available in development profiles only: the
 * active profiles are not empty and all of them are dev, test or lan. Asked for but not on, it says so once and the server
 * starts.
 */
@Slf4j
@Component
public class RuntimePaperPathSwitch implements PaperPathSwitch {

    private static final String KEY = "app.property.intake.paper-path.enabled";
    private static final String INTAKE_KEY = "app.property.intake.enabled";
    private static final Set<String> DEVELOPMENT_PROFILES = Set.of("dev", "test", "lan");

    private final boolean on;

    public RuntimePaperPathSwitch(@Value("${" + KEY + ":false}") boolean asked,
                                  @Value("${" + INTAKE_KEY + ":false}") boolean intakeEnabled, Environment environment) {
        String[] profiles = environment.getActiveProfiles();
        boolean development = profiles.length > 0 && Arrays.stream(profiles).allMatch(DEVELOPMENT_PROFILES::contains);
        this.on = asked && intakeEnabled && development;
        if (asked && !on) {
            log.warn("{} is true but the paper path stays off: {}", KEY,
                    development ? INTAKE_KEY + " is false" : "it is available in development profiles only");
        }
    }

    @Override
    public boolean on() {
        return on;
    }
}
