package vn.sunvibe.listing.core.domain.model.photo;

/** The space a listing photo shows (listing-publish BR-5): exactly one per photo, chosen when it is added. */
public enum SpaceLabel {
    LIVING_ROOM,
    BEDROOM,
    KITCHEN,
    BATHROOM,
    BALCONY,
    COMMON_AREA,
    /** Allowed only while the agreement's photo permission has its exterior part (listing-publish US-3 AC-1). */
    EXTERIOR,
    OTHER
}
