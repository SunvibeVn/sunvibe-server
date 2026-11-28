package vn.sunvibe.listing.core.domain.model.listing;

/**
 * One listing's entry of the set form of the display facts (listing-publish E06-S7c spec E06S7c-D3): the facts, or none
 * when a fact of that listing could not be mapped (an E05 group or a property availability listing does not know), which
 * the listing job counts as not visible (fail closed, E06S1-D9).
 *
 * @param listingId        the listing the entry belongs to
 * @param conditionsOrNull the facts, or null when one of them is unreadable
 */
public record ListingConditions(String listingId, DisplayConditions conditionsOrNull) {

    public ListingConditions {
        if (listingId == null) {
            throw new IllegalArgumentException("an entry of the display facts names its listing");
        }
    }

    /** True when every fact of the listing could be mapped. */
    public boolean readable() {
        return conditionsOrNull != null;
    }
}
