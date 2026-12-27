package vn.sunvibe.listing.core.application.query;

import java.util.List;

/**
 * Query View - one answer of the sitemap feed (listing-detail E07-S4 spec 4.1, E07S4-D8): shown listings only, by code,
 * and the code to ask on with, null when no shown listing follows. {@link #toString()} names no value.
 */
public record ListingSitemapView(List<ListingSitemapEntryView> entries, String nextAfterOrNull) {

    public ListingSitemapView {
        entries = List.copyOf(entries);
    }

    @Override
    public String toString() {
        return "ListingSitemapView[hidden]";
    }
}
