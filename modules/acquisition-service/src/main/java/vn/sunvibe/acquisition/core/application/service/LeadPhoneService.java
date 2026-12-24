package vn.sunvibe.acquisition.core.application.service;

import com.github.f4b6a3.ulid.Ulid;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.acquisition.core.application.usecase.inventory.LeadPhoneUseCase;
import vn.sunvibe.acquisition.core.application.usecase.inventory.LeadPhoneView;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadScalarRepository;

import java.util.Optional;
import java.util.regex.Pattern;

/** Use Case Implementation - LeadPhoneService (property-create paper-owner spec 7.5). No phone is logged or quoted. */
@Service
public class LeadPhoneService implements LeadPhoneUseCase {

    private static final Pattern STORED_FORM = Pattern.compile("\\+84[0-9]{9}");

    private final OwnerLeadScalarRepository leads;

    public LeadPhoneService(OwnerLeadScalarRepository leads) {
        this.leads = leads;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<LeadPhoneView> phoneOf(String leadId) {
        if (leadId == null || !Ulid.isValid(leadId)) {
            return Optional.empty();
        }
        return leads.findPhone(OwnerLeadId.of(leadId))
                .filter(phone -> STORED_FORM.matcher(phone).matches())
                .map(LeadPhoneView::new);
    }
}
