package vn.sunvibe.listing.core.domain.model.listing;

import vn.sunvibe.listing.core.domain.model.photo.PhotoDisplayScope;

import java.time.LocalDate;
import java.util.List;

/**
 * One listing's entry of the set form of the display facts (listing-publish E06-S7c spec E06S7c-D3): the facts, or none
 * when a fact of that listing could not be mapped (an E05 group or a property availability listing does not know), which
 * the listing job counts as not visible (fail closed, E06S1-D9). With them, the survey revisions of the unit's USABLE
 * intake entries (listing-detail E07-S3 spec E07S3-D5), whose visit date the detail read shows. With them too, the end
 * date of the agreement's version that counts as E05's review answer gives it (listing-publish E06-S16a spec
 * E06S16a-D3), which the internal list shows; every other reader ignores it. With them too, the photo labels the owner
 * lets the public see now (listing-publish E06-S14 spec 5.6), of the same review answer.
 *
 * @param listingId              the listing the entry belongs to
 * @param conditionsOrNull       the facts, or null when one of them is unreadable
 * @param usableSourceIds        the unit's usable source revisions; copied, never null, empty for an unreadable entry
 * @param agreementEndDateOrNull E05's end date of the agreement, read as it is, also in an unreadable entry; null when
 *                               E05 gives none
 * @param photos                 the photo labels E05's answer lets the public see; never null, none for an unreadable
 *                               entry and where E05 answers nothing
 */
public record ListingConditions(String listingId, DisplayConditions conditionsOrNull, List<String> usableSourceIds,
                                LocalDate agreementEndDateOrNull, PhotoDisplayScope photos) {

    public ListingConditions {
        if (listingId == null) {
            throw new IllegalArgumentException("an entry of the display facts names its listing");
        }
        usableSourceIds = usableSourceIds == null ? List.of() : List.copyOf(usableSourceIds);
        photos = photos == null ? PhotoDisplayScope.NONE : photos;
    }

    /** An entry with no usable source named, no end date and no photo label. */
    public ListingConditions(String listingId, DisplayConditions conditionsOrNull) {
        this(listingId, conditionsOrNull, List.of(), null, PhotoDisplayScope.NONE);
    }

    /** An entry with no end date and no photo label. */
    public ListingConditions(String listingId, DisplayConditions conditionsOrNull, List<String> usableSourceIds) {
        this(listingId, conditionsOrNull, usableSourceIds, null, PhotoDisplayScope.NONE);
    }

    /** An entry with no photo label. */
    public ListingConditions(String listingId, DisplayConditions conditionsOrNull, List<String> usableSourceIds,
                             LocalDate agreementEndDateOrNull) {
        this(listingId, conditionsOrNull, usableSourceIds, agreementEndDateOrNull, PhotoDisplayScope.NONE);
    }

    /** True when every fact of the listing could be mapped. */
    public boolean readable() {
        return conditionsOrNull != null;
    }
}
