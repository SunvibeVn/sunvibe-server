package vn.sunvibe.listing.core.domain.repository;

import vn.sunvibe.listing.core.domain.model.listing.ArchiveRecord;

/**
 * An earlier listing of a unit and mode as the review page reads it (listing-publish BR-7; E06-S9 spec E06S9-D12): its
 * row and its stored archive record, or none.
 */
public record EarlierListing(ListingRow row, ArchiveRecord archiveOrNull) {

    public EarlierListing {
        if (row == null) {
            throw new IllegalArgumentException("an earlier listing holds its row");
        }
    }
}
