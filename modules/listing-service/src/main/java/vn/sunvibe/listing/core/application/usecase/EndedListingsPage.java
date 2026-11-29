package vn.sunvibe.listing.core.application.usecase;

import java.util.List;

/**
 * One page of the listing job's archive pass (listing-publish E06-S9 spec E06S9-D8, D9): the ids of the page's listings
 * whose agreement E05 answers ended, in id order; the last id the page read, the next page's cursor whether or not that
 * listing ended; and whether the page held as many listings as asked, so another may follow.
 */
public record EndedListingsPage(List<String> endedListingIds, String lastIdOrNull, boolean full) {

    public EndedListingsPage {
        endedListingIds = List.copyOf(endedListingIds);
    }
}
