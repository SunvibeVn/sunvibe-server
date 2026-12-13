package vn.sunvibe.brokerage.core.infrastructure.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import vn.sunvibe.brokerage.core.application.shared.AgreementSwitches;

import java.util.Arrays;
import java.util.Set;

/**
 * The agreement switches as configured (E05-S4 spec S4-D8): sending to owners is off unless the environment turns it on
 * (brokerage-agreement BR-19). The landlord's online answers (brokerage-agreement BR-10, E-19; E05-S11 spec S11-D16) are
 * decided once, here: open only when their property is true and the active-profile set is non-empty and entirely inside
 * {dev, test, lan}, the rule of survey-media's MediaProfileGuard (an empty set counts as production). So the prod
 * profile, alone or with any other, closes them whatever a property or an environment variable sets. The fee-name check
 * (brokerage-agreement E-16, D9-20; E05-S9a spec S9a-D12) uses the same guard the other way round: on by default, and
 * off only when its property is false under such a profile set, so every deployed environment enforces it.
 */
@Component
public class RuntimeAgreementSwitches implements AgreementSwitches {

    private static final Set<String> NON_PRODUCTION_PROFILES = Set.of("dev", "test", "lan");

    private final boolean ownerSendingEnabled;
    private final boolean ownerOnlineAnswersEnabled;
    private final boolean feeNameCheckEnabled;

    public RuntimeAgreementSwitches(
            @Value("${app.brokerage.owner-sending.enabled:false}") boolean ownerSendingEnabled,
            @Value("${app.brokerage.owner-online-answers.enabled:false}") boolean ownerOnlineAnswersEnabled,
            @Value("${app.brokerage.fee-name-check.enabled:true}") boolean feeNameCheckEnabled,
            Environment environment) {
        String[] profiles = environment.getActiveProfiles();
        boolean nonProduction = profiles.length > 0
                && Arrays.stream(profiles).allMatch(NON_PRODUCTION_PROFILES::contains);
        this.ownerSendingEnabled = ownerSendingEnabled;
        this.ownerOnlineAnswersEnabled = ownerOnlineAnswersEnabled && nonProduction;
        this.feeNameCheckEnabled = feeNameCheckEnabled || !nonProduction;
    }

    @Override
    public boolean ownerSendingEnabled() {
        return ownerSendingEnabled;
    }

    @Override
    public boolean ownerOnlineAnswersEnabled() {
        return ownerOnlineAnswersEnabled;
    }

    @Override
    public boolean feeNameCheckEnabled() {
        return feeNameCheckEnabled;
    }
}
