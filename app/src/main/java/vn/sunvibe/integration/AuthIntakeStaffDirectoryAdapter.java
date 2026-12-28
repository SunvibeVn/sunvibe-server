package vn.sunvibe.integration;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.auth.core.application.usecase.staff.LeadAssigneeAccountUseCase;
import vn.sunvibe.property.core.application.shared.external.user.StaffDirectoryPort;

import java.util.Collection;
import java.util.Map;

/**
 * Cross-module composition (property-create paper-owner spec 7.1; ADR-009): answers property-service's staff names with
 * auth-service's published {@link LeadAssigneeAccountUseCase#findStaffDisplayNames}. Property asks only for the staff who
 * recorded a withdrawal on a lead, and only for a manager who may read that lead. An empty question costs no lookup.
 */
@Component
@RequiredArgsConstructor
public class AuthIntakeStaffDirectoryAdapter implements StaffDirectoryPort {

    private final LeadAssigneeAccountUseCase accounts;

    @Override
    public Map<String, String> displayNames(Collection<String> userIds) {
        return userIds.isEmpty() ? Map.of() : accounts.findStaffDisplayNames(userIds);
    }
}
