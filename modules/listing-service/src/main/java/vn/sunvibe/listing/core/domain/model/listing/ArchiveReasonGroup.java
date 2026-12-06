package vn.sunvibe.listing.core.domain.model.listing;

/**
 * Why a listing was archived (listing-publish US-9 AC-1, AC-2; E06-S9 spec E06S9-D3): four groups a person picks and one
 * the system records when the listing's own agreement reaches a final state. A request never carries the system's group.
 */
public enum ArchiveReasonGroup {
    /** The unit is let. */
    UNIT_LET,
    /** The listing was created in error or duplicates another. */
    CREATED_IN_ERROR,
    /** Sunvibe stopped advertising the unit. */
    ADVERTISING_ENDED,
    /** Any other reason, told in the note. */
    OTHER,
    /** listing-publish US-9 AC-1: the listing's agreement ended; recorded by the system only. */
    AGREEMENT_ENDED;

    /** True for the system's group only: an archive by the system has no actor and no note (E06S9-D4). */
    public boolean bySystem() {
        return this == AGREEMENT_ENDED;
    }
}
