package vn.sunvibe.acquisition.core.application.query;

import java.util.List;

/**
 * One page of a lead's History, newest first. The total counts the whole History; the cursor, null on the last page,
 * asks for the page of older rows (SV-055).
 */
public record LeadActivityPageView(List<LeadActivityView> items, long totalElements, boolean hasMore,
                                   String nextCursor) {

    public LeadActivityPageView {
        items = List.copyOf(items);
    }
}
