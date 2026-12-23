package vn.sunvibe.listing.core.domain.model.listing;

/**
 * The part of a revision a submission rule names (listing-publish US-2 AC-4; E06-S2 spec E06S2-D7): the title, the
 * description, the terms snapshot, one fee name of the snapshot (E06-S7 spec E06S7-D10, LP-15), the cover photo, the
 * photos' files (E06-S13 spec 3.3) and the photo captions (E06-S11 spec 5.2, E06S11-D17).
 */
public enum RevisionPart {
    TITLE,
    DESCRIPTION,
    TERMS,
    FEE_NAME,
    PHOTO_COVER,
    PHOTO_FILE,
    PHOTO_CAPTION
}
