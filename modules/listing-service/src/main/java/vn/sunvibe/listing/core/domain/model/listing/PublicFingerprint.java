package vn.sunvibe.listing.core.domain.model.listing;

import java.time.LocalDate;

/**
 * The last public fingerprint the listing job saw of a listing (listing-publish E06-S7c spec E06S7c-D4; ADR-012 decision
 * 6): whether the public read would show it, the listing's data version, the KT-1 date the public answer carries
 * (listing-detail E07-S3 spec E07S3-D10) and the photo labels the page may show (listing-publish E06-S14 spec 5.6), the
 * last two set only when the listing is visible. The staged revision is added by its own slice. A change of any
 * component, or no stored fingerprint, makes the job append the listing's signal. It is never a source of visibility.
 *
 * @param visible           the public read would show the listing now
 * @param listingRowVersion the listing row's data version ({@code listings.row_version})
 * @param visitedOnOrNull   the KT-1 date of the public answer; null when the listing is not visible or no source holds
 * @param interiorPhotos    the page may show the photos labelled interior; false when the listing is not visible or
 *                          photo publication is off
 * @param exteriorPhotos    the same for the photos labelled exterior
 */
public record PublicFingerprint(boolean visible, long listingRowVersion, LocalDate visitedOnOrNull,
                                boolean interiorPhotos, boolean exteriorPhotos) {

    public PublicFingerprint {
        if (listingRowVersion < 0) {
            throw new IllegalArgumentException("a listing's data version is never negative");
        }
    }

    /** A fingerprint without a KT-1 date, as every row stored before the date, and without a photo label. */
    public PublicFingerprint(boolean visible, long listingRowVersion) {
        this(visible, listingRowVersion, null);
    }

    /** A fingerprint without a photo label, as every row stored before the labels. */
    public PublicFingerprint(boolean visible, long listingRowVersion, LocalDate visitedOnOrNull) {
        this(visible, listingRowVersion, visitedOnOrNull, false, false);
    }

    /** True when none is stored or a component differs from the stored fingerprint. */
    public boolean differsFrom(PublicFingerprint storedOrNull) {
        return storedOrNull == null || !equals(storedOrNull);
    }
}
