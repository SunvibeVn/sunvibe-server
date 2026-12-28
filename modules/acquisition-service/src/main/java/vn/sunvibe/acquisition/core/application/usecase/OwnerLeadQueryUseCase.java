package vn.sunvibe.acquisition.core.application.usecase;

import vn.sunvibe.acquisition.core.application.query.LeadActivityPageView;
import vn.sunvibe.acquisition.core.application.query.LeadIntentChangePageView;
import vn.sunvibe.acquisition.core.application.query.LeadListQuery;
import vn.sunvibe.acquisition.core.application.query.OwnerLeadDetail;
import vn.sunvibe.acquisition.core.application.query.OwnerLeadSummary;
import vn.sunvibe.acquisition.core.domain.model.lead.LeadViewer;
import vn.sunvibe.acquisition.core.domain.repository.PageResult;

/**
 * Use Case - OwnerLeadQueryUseCase
 * <p>
 * Staff read the owner-lead queue. Only leads the viewer may see are listed or opened: a SALE sees only the leads
 * assigned to them (acquisition-owner-lead-queue BR-1). Opening a lead is recorded in the access log
 * (acquisition-owner-lead-queue BR-7), listing is not.
 */
public interface OwnerLeadQueryUseCase {

    /** One page of the queue, newest first. */
    PageResult<OwnerLeadSummary> list(LeadViewer viewer, LeadListQuery query);

    /**
     * The detail of one lead without its History, and one access-log row for the viewer.
     *
     * @throws vn.sunvibe.acquisition.core.application.exception.OwnerLeadNotFoundException the lead is unknown or
     *                                                                                      not visible to the viewer
     */
    OwnerLeadDetail get(LeadViewer viewer, String leadId);

    /**
     * One page of the History of one lead, newest first, and one access-log row for the viewer: the notes may hold
     * personal data, as in the detail.
     *
     * @param cursorOrNull the cursor of the page before, in digits; null for the newest rows. One that names no row
     *                     of this lead gives an empty page
     * @throws vn.sunvibe.acquisition.core.application.exception.OwnerLeadNotFoundException the lead is unknown or
     *                                                                                      not visible to the viewer
     */
    LeadActivityPageView history(LeadViewer viewer, String leadId, String cursorOrNull);

    /**
     * One page of the requirement changes that started a cycle before {@code beforeCycle}, newest first, and one
     * access-log row for the viewer: reason and basis are private survey content (survey-schedule BR-5).
     *
     * @throws vn.sunvibe.acquisition.core.application.exception.OwnerLeadNotFoundException the lead is unknown or
     *                                                                                      not visible to the viewer
     */
    LeadIntentChangePageView intentChanges(LeadViewer viewer, String leadId, int beforeCycle);
}
