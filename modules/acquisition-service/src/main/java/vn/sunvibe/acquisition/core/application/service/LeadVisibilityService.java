package vn.sunvibe.acquisition.core.application.service;

import com.github.f4b6a3.ulid.Ulid;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.acquisition.core.application.shared.LeadVisibility;
import vn.sunvibe.acquisition.core.application.usecase.inventory.LeadAssigneeView;
import vn.sunvibe.acquisition.core.application.usecase.inventory.LeadVisibilityUseCase;
import vn.sunvibe.acquisition.core.application.usecase.survey.SurveyLeadAccess;
import vn.sunvibe.acquisition.core.application.usecase.survey.SurveyLeadViewer;
import vn.sunvibe.acquisition.core.domain.model.lead.LeadAccess;
import vn.sunvibe.acquisition.core.domain.model.lead.LeadViewer;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadScalarRepository;

import java.util.Optional;

/**
 * Use Case Implementation - LeadVisibilityService
 * <p>
 * Who sees a lead, from its assignee alone (property-create paper-owner spec 6.2, 7.5). The rule is
 * {@link LeadVisibility#candidateViewer}: when it names a user, the lead must be assigned to that user.
 */
@Service
public class LeadVisibilityService implements LeadVisibilityUseCase {

    private final OwnerLeadScalarRepository leads;

    public LeadVisibilityService(OwnerLeadScalarRepository leads) {
        this.leads = leads;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<LeadAssigneeView> findVisibleAssignee(String leadId, SurveyLeadViewer viewer) {
        Optional<String> requiredAssignee = LeadVisibility.candidateViewer(leadViewer(viewer));
        if (leadId == null || !Ulid.isValid(leadId)) {
            return Optional.empty();
        }
        return leads.findAssignee(OwnerLeadId.of(leadId))
                .filter(row -> requiredAssignee.isEmpty()
                        || requiredAssignee.get().equals(row.assignedUserIdOrNull()))
                .map(row -> new LeadAssigneeView(row.assignedUserIdOrNull()));
    }

    private static LeadViewer leadViewer(SurveyLeadViewer viewer) {
        return new LeadViewer(viewer.userId(),
                viewer.access() == SurveyLeadAccess.ALL ? LeadAccess.ALL : LeadAccess.OWN);
    }
}
