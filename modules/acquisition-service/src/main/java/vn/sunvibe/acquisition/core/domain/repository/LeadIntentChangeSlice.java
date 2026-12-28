package vn.sunvibe.acquisition.core.domain.repository;

import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadIntentChange;

import java.util.List;

/**
 * The newest requirement changes of a lead, newest first, and the number of all its changes, both as one read saw them.
 * Lives with the domain repositories because they return it.
 */
public record LeadIntentChangeSlice(List<OwnerLeadIntentChange> items, long totalElements) {

    public LeadIntentChangeSlice {
        items = List.copyOf(items);
    }
}
