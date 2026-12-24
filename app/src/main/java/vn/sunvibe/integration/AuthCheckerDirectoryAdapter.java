package vn.sunvibe.integration;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.auth.core.application.usecase.staff.ActiveManagerAccountUseCase;
import vn.sunvibe.property.core.application.shared.external.user.CheckerDirectoryPort;

import java.util.Set;

/**
 * Cross-module composition (property-create paper-owner spec 7.5, ADR-009): answers property-service's question who may
 * still check a landlord with auth-service's published, viewer-less {@link ActiveManagerAccountUseCase}. An empty answer
 * stays empty and reads as nobody; a failure passes through (PL-23).
 */
@Component
@RequiredArgsConstructor
public class AuthCheckerDirectoryAdapter implements CheckerDirectoryPort {

    private final ActiveManagerAccountUseCase managers;

    @Override
    public Set<String> activeCheckers() {
        return Set.copyOf(managers.activeManagers());
    }
}
