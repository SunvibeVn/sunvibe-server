package vn.sunvibe.listing.core.application.command;

import vn.sunvibe.listing.core.domain.model.photo.PhotoArrangement;

/**
 * Set the order and the cover of a Draft's photos, all of them at once (listing-publish US-3, BR-5; E06-S13 spec 4.1).
 *
 * @param revisionNoOrNull the revision named in the path; null when the path did not name a well-formed number
 */
public record PhotoArrangeCommand(String listingId, Integer revisionNoOrNull, PhotoArrangement arrangement) {
}
