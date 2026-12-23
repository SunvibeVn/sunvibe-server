package vn.sunvibe.integration;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.acquisition.core.application.usecase.inventory.LeadPhoneUseCase;
import vn.sunvibe.auth.core.application.usecase.staff.StaffPhoneUseCase;
import vn.sunvibe.property.core.application.shared.external.lead.LeadPhoneFacts;
import vn.sunvibe.property.core.application.shared.external.lead.LeadPhonePort;

import java.util.Optional;
import java.util.Set;

/**
 * Cross-module composition (property-create paper-owner spec 7.5, ADR-009): compares a phone with the lead's and asks
 * whether the lead's is a staff phone, with acquisition-service's published {@link LeadPhoneUseCase} and auth-service's
 * {@link StaffPhoneUseCase}. It asks two providers because neither module may hold the other's answer: the lead's phone
 * stays here, and property-service gets two yes-or-no answers. Only a clear no reads as no staff phone (PL-23); a failure
 * passes through. It logs nothing.
 */
@Component
@RequiredArgsConstructor
public class AcquisitionLeadPhoneAdapter implements LeadPhonePort {

    private final LeadPhoneUseCase leadPhones;
    private final StaffPhoneUseCase staffPhones;

    @Override
    public Optional<LeadPhoneFacts> facts(String leadId, String phoneOrNull) {
        return leadPhones.phoneOf(leadId).map(lead -> new LeadPhoneFacts(lead.phone().equals(phoneOrNull),
                staffPhones.staffPhones(Set.of(lead.phone())).getOrDefault(lead.phone(), true)));
    }
}
