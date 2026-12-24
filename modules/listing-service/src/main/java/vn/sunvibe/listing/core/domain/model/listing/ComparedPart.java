package vn.sunvibe.listing.core.domain.model.listing;

/**
 * A part of a revision that differs from the live revision (listing-publish US-4 AC-2; E06-S6 spec E06S6-D12), in this
 * fixed order: the title, the description, the fourteen features, the terms compared by value, and the photos with their
 * order and cover (E06-S13 spec 4.8). A revision does not hold its photos, so {@link ListingRevision#changedPartsFrom}
 * never answers {@link #PHOTOS}: the read that knows both sides' photos adds it.
 */
public enum ComparedPart {
    TITLE,
    DESCRIPTION,
    FEATURES,
    TERMS,
    PHOTOS
}
