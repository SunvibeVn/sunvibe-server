package vn.sunvibe.listing.core.domain.model.listing;

import java.util.List;

/**
 * The checklist an approval confirms (listing-publish BR-7; E06-S4 spec E06S4-D6, E06-S13 spec 5.1): the seven items of
 * BR-7 in its order. Version 1 had no photos (item 2) and no earlier listings (item 7); a stored decision keeps the
 * version it was made under.
 */
public enum ReviewCheck {
    /** BR-7 item 1: the photos, text, features and terms match the unit. */
    CONTENT_MATCHES_UNIT,
    /** BR-7 item 2: the photos follow the photo rules (listing-publish BR-5). */
    PHOTOS_FOLLOW_RULES,
    /** BR-7 item 3: the text, the fee names of the terms included, follows the listing rules (listing BR-10). */
    TEXT_FOLLOWS_RULES,
    /** BR-7 item 4: rent, deposit and every mandatory fee equal the agreement version; the system compares them. */
    TERMS_MATCH_AGREEMENT,
    /** BR-7 item 5: no sign of a fake listing, or of photos or content taken from elsewhere. */
    NO_FRAUD_SIGNS,
    /** BR-7 item 6: the agreement's end and the current advertising right were checked. */
    AGREEMENT_END_AND_RIGHT,
    /** BR-7 item 7: the unit's earlier listings and takedowns were checked. */
    EARLIER_LISTINGS_CHECKED;

    /** The checklist version an approval confirms now. */
    public static final int CHECKLIST_VERSION = 2;

    /** The codes of checklist version 1, in checklist order: what a decision stored under it confirmed. */
    public static final List<ReviewCheck> VERSION_1 = List.of(CONTENT_MATCHES_UNIT, TEXT_FOLLOWS_RULES,
            TERMS_MATCH_AGREEMENT, NO_FRAUD_SIGNS, AGREEMENT_END_AND_RIGHT);

    /** The codes of checklist version 2, in checklist order. */
    public static final List<ReviewCheck> VERSION_2 = List.of(values());
}
