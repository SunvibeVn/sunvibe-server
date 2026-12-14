package vn.sunvibe.listing.core.domain.model.listing;

import java.util.List;

/**
 * One listing's entry of the set form of the display facts (listing-publish E06-S7c spec E06S7c-D3): the facts, or none
 * when a fact of that listing could not be mapped (an E05 group or a property availability listing does not know), which
 * the listing job counts as not visible (fail closed, E06S1-D9). With them, the survey revisions of the unit's USABLE
 * intake entries (listing-detail E07-S3 spec E07S3-D5), whose visit date the detail read shows.
 *
 * @param listingId        the listing the entry belongs to
 * @param conditionsOrNull the facts, or null when one of them is unreadable
 * @param usableSourceIds  the unit's usable source revisions; copied, never null, empty for an unreadable entry
 */
public record ListingConditions(String listingId, DisplayConditions conditionsOrNull, List<String> usableSourceIds) {

    public ListingConditions {
        if (listingId == null) {
            throw new IllegalArgumentException("an entry of the display facts names its listing");
        }
        usableSourceIds = usableSourceIds == null ? List.of() : List.copyOf(usableSourceIds);
    }

    /** An entry with no usable source named. */
    public ListingConditions(String listingId, DisplayConditions conditionsOrNull) {
        this(listingId, conditionsOrNull, List.of());
    }

    /** True when every fact of the listing could be mapped. */
    public boolean readable() {
        return conditionsOrNull != null;
    }
}
