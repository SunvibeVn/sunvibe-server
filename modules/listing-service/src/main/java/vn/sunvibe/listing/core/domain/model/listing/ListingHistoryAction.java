package vn.sunvibe.listing.core.domain.model.listing;

/**
 * What a row of a listing's history records (listing BR-3: every transition records its actor, time and revision).
 * Later slices add their actions; the stored column has no CHECK, so they need no migration.
 */
public enum ListingHistoryAction {
    CREATED,
    /** listing-publish US-2 AC-6: a new empty Draft. */
    REVISION_STARTED,
    /** listing-publish US-2 AC-1, AC-3: a Draft's title, description and features saved. */
    REVISION_SAVED,
    /** listing-publish US-2 AC-2: a terms snapshot taken from E05. */
    TERMS_CAPTURED,
    /** listing-publish US-2 AC-4, AC-5: a Draft submitted for review. */
    REVISION_SUBMITTED,
    /** listing-publish US-2 AC-5: a Pending review revision withdrawn. */
    REVISION_WITHDRAWN,
    /** listing-publish US-6 AC-1: a contact with the person letting the unit recorded; no revision, outcome or note. */
    FRESHNESS_RECORDED,
    /**
     * listing-publish US-4 AC-3: a Pending review revision approved (E06-S4 spec E06S4-D9); its try to go live records
     * its own row (E06-S6 spec E06S6-D7).
     */
    REVISION_APPROVED,
    /** listing-publish US-4 AC-3: a Pending review revision returned as Needs changes; no reason or note here. */
    REVISION_RETURNED,
    /** listing-publish US-4 AC-3: a Pending review revision rejected; no group or note here. */
    REVISION_REJECTED,
    /** listing-publish BR-6: an approved revision still waiting, cancelled by a later approval (E06S4-D9). */
    APPROVAL_CANCELLED,
    /**
     * listing-publish US-2 AC-6: a Live, Approved or Needs changes revision copied into a new Draft (E06-S4 spec
     * E06S4-D14; E06-S6 spec E06S6-D10).
     */
    REVISION_COPIED,
    /** listing-publish US-5 AC-1, AC-4: an approved revision put live by the assigned Sale, who is the actor. */
    REVISION_PUT_LIVE,
    /** listing-publish US-5 AC-3: an approved revision put live by its approval's try; no actor (E06S6-D6). */
    REVISION_PUT_LIVE_ON_APPROVAL,
    /** listing-publish US-5 AC-3: an approved revision put live by a valid freshness confirmation's try; no actor. */
    REVISION_PUT_LIVE_ON_CONFIRMATION,
    /** listing-publish BR-6: the live revision replaced by a newer one going live; the actor of that put live. */
    REVISION_REPLACED,
    /** listing-publish US-8 AC-1, E06S8-D11: a Published listing paused; actor and time, no revision, no reason. */
    LISTING_PAUSED,
    /** listing-publish US-8 AC-2, E06S8-D11: a Paused listing resumed; actor and time, no revision. */
    LISTING_RESUMED,
    /** listing-publish US-8 AC-3, E06S8-D11: a listing urgently unpublished; actor and time, no revision, no reason. */
    LISTING_TAKEN_DOWN,
    /** listing-publish US-8 AC-4, E06S8-D11: an urgently unpublished listing reinstated; actor and time, no revision. */
    LISTING_REINSTATED,
    /** listing-publish US-5 AC-3, E06S8-D11: an approved revision put live by the resume's try; no actor (E06S8-D6). */
    REVISION_PUT_LIVE_ON_RESUME,
    /** listing-publish US-5 AC-3, E06S8-D11: an approved revision put live by a reinstatement's try; no actor. */
    REVISION_PUT_LIVE_ON_REINSTATEMENT,
    /** listing-publish US-9 AC-1, AC-2 (E06S9-D16): a listing archived; the actor, none for the system; no revision. */
    LISTING_ARCHIVED,
    /** listing-publish US-9 AC-2 (E06S9-D5): a revision not yet live cancelled by the archive; the archive's actor. */
    REVISION_CANCELLED_ON_ARCHIVE,
    /** listing-publish BR-12 (E06S9-D11): an approval handled the open takedown marks; the reviewer and the revision. */
    TAKEDOWN_MARKS_HANDLED,
    /** listing-publish US-3 AC-2 (E06-S11 spec 5.8): a photo's file received into a Draft; the uploader, an author. */
    PHOTO_ADDED,
    /** listing-publish US-3 (E06-S11 spec 3.3): a received photo taken out of a Draft; who removed it, an author. */
    PHOTO_REMOVED,
    /** listing-publish US-3 AC-4 (E06-S13 spec 3.2): order or cover of a Draft's photos set; who set it, an author. */
    PHOTOS_ARRANGED
}
