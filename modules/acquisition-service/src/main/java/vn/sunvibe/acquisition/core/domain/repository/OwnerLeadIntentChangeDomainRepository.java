package vn.sunvibe.acquisition.core.domain.repository;

import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadIntentChange;

import java.util.List;

/**
 * Domain repository of the requirement changes of a lead. Insert-only: a change is never updated or deleted.
 */
public interface OwnerLeadIntentChangeDomainRepository {

    void save(OwnerLeadIntentChange change);

    /**
     * At most {@code limit} changes of one lead, the one that started the latest cycle first, with the number of all
     * its changes.
     */
    LeadIntentChangeSlice findNewest(OwnerLeadId leadId, int limit);

    /**
     * At most {@code limit} changes of one lead that started a cycle before {@code beforeCycle}, the latest first. A
     * lead has one change per cycle, so the cycle alone marks the place; it only grows and rows are never changed, so a
     * later change moves none of these.
     */
    List<OwnerLeadIntentChange> findBefore(OwnerLeadId leadId, int beforeCycle, int limit);
}
