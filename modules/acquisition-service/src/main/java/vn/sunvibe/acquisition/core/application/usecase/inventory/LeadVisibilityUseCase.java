package vn.sunvibe.acquisition.core.application.usecase.inventory;

import vn.sunvibe.acquisition.core.application.usecase.survey.SurveyLeadViewer;

import java.util.Optional;

/**
 * Use Case - LeadVisibilityUseCase
 * <p>
 * Whether a staff member sees a lead, answered before a command of property-service takes its locks (property-create
 * paper-owner spec 6.2, 7.5, ADR-009). It has a viewer, so it is no viewer-less read. It writes nothing, takes no lock
 * and works without a transaction around it.
 */
public interface LeadVisibilityUseCase {

    /**
     * The same answer to "may this viewer see it" as {@link LeadIntakeUseCase#findVisible}, without loading the lead, so
     * that a locked read later in the same transaction is the first load of its row. Empty for a lead the viewer may not
     * see exactly as for an unknown one or a malformed id (acquisition-owner-lead-queue BR-2).
     */
    Optional<LeadAssigneeView> findVisibleAssignee(String leadId, SurveyLeadViewer viewer);
}
