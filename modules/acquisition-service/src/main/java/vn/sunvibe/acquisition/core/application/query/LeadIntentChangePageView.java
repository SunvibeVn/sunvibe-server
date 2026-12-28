package vn.sunvibe.acquisition.core.application.query;

import java.util.List;

/**
 * One page of the older requirement changes of a lead, newest first; {@code hasMore} tells whether changes older than
 * the last one exist. The newest changes of all are in {@link OwnerLeadDetail#intentChanges()}.
 */
public record LeadIntentChangePageView(List<IntentChangeView> items, boolean hasMore) {

    public LeadIntentChangePageView {
        items = List.copyOf(items);
    }
}
