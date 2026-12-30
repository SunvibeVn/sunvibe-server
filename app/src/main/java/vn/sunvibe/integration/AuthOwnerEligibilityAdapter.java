package vn.sunvibe.integration;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.auth.core.application.usecase.role.OwnerStandingUseCase;
import vn.sunvibe.brokerage.core.application.shared.external.account.OwnerEligibilityPort;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Cross-module composition (ADR-009; ADR-012 decision 2, read 4): answers which landlords of a set hold no staff role
 * (brokerage-agreement BR-4) with auth-service's published {@link OwnerStandingUseCase}. Whether a landlord may sign in is
 * not asked here. It only translates, and joins the caller's transaction.
 */
@Component
@RequiredArgsConstructor
public class AuthOwnerEligibilityAdapter implements OwnerEligibilityPort {

    private final OwnerStandingUseCase standings;

    @Override
    public Set<String> nonStaffAccounts(Collection<String> userIds) {
        return standings.ownerStandings(userIds).entrySet().stream()
                .filter(entry -> entry.getValue().nonStaffAccount())
                .map(Map.Entry::getKey)
                .collect(Collectors.toUnmodifiableSet());
    }
}
