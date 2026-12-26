package vn.sunvibe.acquisition.core.domain.repository;

import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadIntentChange;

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
}
