package vn.sunvibe.listing.core.domain.model.listing;

/**
 * The moments an approved revision tries to go live (listing-publish US-5 AC-3; E06-S6 spec E06S6-D1, D6; E06-S8 spec
 * E06S8-D6): the Sale's command, the reviewer's approval, the Sale's valid freshness confirmation, the resume and the
 * reinstatement to Unpublished or Published. Each records its own history action; only the Sale's command has an actor.
 */
public enum PutLiveMoment {
    SALE_COMMAND,
    APPROVAL,
    VALID_CONFIRMATION,
    /** listing-publish US-8 AC-2, E06S8-D6: the resume of a Paused listing tries the waiting Approved revision. */
    RESUME,
    /** listing-publish US-8 AC-4, E06S8-D6: a reinstatement to Unpublished or Published tries it. */
    REINSTATEMENT
}
