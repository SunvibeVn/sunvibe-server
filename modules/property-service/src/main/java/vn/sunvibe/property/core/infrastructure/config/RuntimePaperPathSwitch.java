package vn.sunvibe.property.core.infrastructure.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.PaperPathSwitch;

/**
 * The switch of the paper path as configured (property-create paper-owner spec 4.8), decided once at the start: off unless an
 * environment turns it on beside the intake. Asked for while the intake is off, it says so once and the server starts.
 */
@Slf4j
@Component
public class RuntimePaperPathSwitch implements PaperPathSwitch {

    private static final String KEY = "app.property.intake.paper-path.enabled";
    private static final String INTAKE_KEY = "app.property.intake.enabled";

    private final boolean on;

    public RuntimePaperPathSwitch(@Value("${" + KEY + ":false}") boolean asked,
                                  @Value("${" + INTAKE_KEY + ":false}") boolean intakeEnabled) {
        this.on = asked && intakeEnabled;
        if (asked && !on) {
            log.warn("{} is true but the paper path stays off: {} is false", KEY, INTAKE_KEY);
        }
    }

    @Override
    public boolean on() {
        return on;
    }
}
