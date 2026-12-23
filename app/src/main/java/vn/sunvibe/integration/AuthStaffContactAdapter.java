package vn.sunvibe.integration;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.auth.core.application.usecase.staff.StaffPhoneUseCase;
import vn.sunvibe.property.core.application.shared.external.user.StaffContactPort;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Cross-module composition (property-create paper-owner spec 7.5, ADR-009): answers property-service's question about
 * staff phones with auth-service's published, viewer-less {@link StaffPhoneUseCase}. Only a clear no reads as no: a phone
 * the provider left out is a staff phone (PL-23). A failure passes through. It logs nothing.
 */
@Component
@RequiredArgsConstructor
public class AuthStaffContactAdapter implements StaffContactPort {

    private final StaffPhoneUseCase staffPhones;

    @Override
    public Map<String, Boolean> standings(Set<String> phones) {
        Map<String, Boolean> answer = staffPhones.staffPhones(phones);
        Map<String, Boolean> standings = new HashMap<>();
        phones.forEach(phone -> standings.put(phone, answer.getOrDefault(phone, true)));
        return Collections.unmodifiableMap(standings);
    }
}
