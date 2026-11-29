package vn.sunvibe.listing.core.domain.repository;

import vn.sunvibe.listing.core.domain.model.listing.TakedownRecord;

/**
 * One takedown of an earlier listing as the review page shows it (listing-publish BR-7, BR-12; E06-S9 spec E06S9-D12):
 * the record, open or reinstated, and whether an approval handled it as a mark.
 */
public record TakedownEntry(TakedownRecord takedown, boolean markHandled) {

    public TakedownEntry {
        if (takedown == null) {
            throw new IllegalArgumentException("an entry holds its takedown");
        }
    }

    /** True once a reinstatement closed the takedown. */
    public boolean reinstated() {
        return !takedown.open();
    }
}
