package vn.sunvibe.listing.core.application.query;

import java.util.List;

/**
 * Query View - one page of the public list (listing-search E07-S13 spec E07S13-D7): its cards, in the order asked for
 * (listing-search BR-4), the count of the shown listings that match the filters up to 1,000, whether more than 1,000 do,
 * and whether a next page exists within the 50 pages. {@link #toString()} names no value.
 */
public record ListingPublicListView(List<ListingPublicCardView> cards, int count, boolean countCapped,
                                    boolean hasNext) {

    public ListingPublicListView {
        cards = List.copyOf(cards);
    }

    @Override
    public String toString() {
        return "ListingPublicListView[hidden]";
    }
}
