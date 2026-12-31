package vn.sunvibe.listing.core.application.query;

import vn.sunvibe.listing.core.domain.model.listing.RevisionFeatures;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.RevisionTerms;

import java.time.LocalDate;
import java.util.List;

/**
 * Query View - a revision's public data as it would be published, for the staff who read the listing (listing-publish
 * E06-S7 spec section 4.2, E06S7-D9; US-2 AC-3): the groups of the anonymous answer from the revision itself, its unit
 * fields and the snapshot's place names absent until its submission took them, its terms absent until a snapshot was
 * taken, {@code liveOnOrNull} only once it went live, and the listing's KT-3 date now, absent without a valid
 * confirmation. {@code photos} are the photos it would show if it went live now, in their order, and {@code
 * photosTakenOnOrNull} the earliest day one of them was taken, null without a photo (listing-publish E06-S14 spec 4.1):
 * the photo permission is the one display condition it follows. {@link #toString()} names no value.
 */
public record ListingPublicPreviewView(int revisionNo, RevisionStatus revisionStatus, String code,
                                       String transactionType, String propertyTypeOrNull, String provinceCodeOrNull,
                                       String provinceNameOrNull, String wardCodeOrNull, String wardNameOrNull,
                                       Integer bedroomsOrNull, Integer bathroomsOrNull, Double areaSqmOrNull,
                                       RevisionTerms termsOrNull, String titleOrNull, String descriptionOrNull,
                                       RevisionFeatures features, LocalDate liveOnOrNull,
                                       LocalDate lastConfirmedOnOrNull, List<Photo> photos,
                                       LocalDate photosTakenOnOrNull) {

    public ListingPublicPreviewView {
        photos = List.copyOf(photos);
    }

    @Override
    public String toString() {
        return "ListingPublicPreviewView[" + revisionNo + "]";
    }

    /** One photo of the revision: its id, whether the page would have it as its cover, and its caption. */
    public record Photo(String photoId, boolean cover, String captionOrNull) {

        /** A caption never reaches a log through this text (SV-388 item 4). */
        @Override
        public String toString() {
            return "Photo[" + photoId + ", cover=" + cover + "]";
        }
    }
}
