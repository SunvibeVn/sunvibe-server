package vn.sunvibe.listing.core.application.shared;

/**
 * Whether photos are shown to the public at all, and whether there is a store their public copies can be removed from
 * (listing-publish E06-S14 spec 5.10; ADR-013 amendment, point 7). The start-up has checked that publication is on only
 * with a store. Removals, the sweep and their alerts look at the store alone.
 */
public record PhotoPublicationSettings(boolean publicationEnabled, boolean storeConfigured) {

    /** As every instance runs that nobody has turned on. */
    public static final PhotoPublicationSettings OFF = new PhotoPublicationSettings(false, false);
}
