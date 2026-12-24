package vn.sunvibe.integration;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.acquisition.core.application.usecase.inventory.LeadVisibilityUseCase;
import vn.sunvibe.acquisition.core.application.usecase.survey.SurveyLeadAccess;
import vn.sunvibe.acquisition.core.application.usecase.survey.SurveyLeadViewer;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeViewer;
import vn.sunvibe.property.core.application.shared.external.lead.LeadVisibilityFacts;
import vn.sunvibe.property.core.application.shared.external.lead.LeadVisibilityPort;

import java.util.Optional;

/**
 * Cross-module composition (property-create paper-owner spec 6.2, 7.5, ADR-009): answers property-service's first look at
 * a lead with acquisition-service's published {@link LeadVisibilityUseCase}. It only translates records; a failure passes
 * through.
 */
@Component
@RequiredArgsConstructor
public class AcquisitionLeadVisibilityAdapter implements LeadVisibilityPort {

    private final LeadVisibilityUseCase leads;

    @Override
    public Optional<LeadVisibilityFacts> facts(String leadId, IntakeViewer actor) {
        SurveyLeadViewer viewer = new SurveyLeadViewer(actor.userId(),
                actor.seesAllLeads() ? SurveyLeadAccess.ALL : SurveyLeadAccess.OWN);
        return leads.findVisibleAssignee(leadId, viewer)
                .map(view -> new LeadVisibilityFacts(view.assignedUserIdOrNull()));
    }
}
