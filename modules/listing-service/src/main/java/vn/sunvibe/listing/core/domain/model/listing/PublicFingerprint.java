package vn.sunvibe.listing.core.domain.model.listing;

/**
 * The last public fingerprint the listing job saw of a listing (listing-publish E06-S7c spec E06S7c-D4; ADR-012 decision
 * 6): whether the public read would show it, and the listing's data version. This slice keeps these two; the photo labels,
 * the staged revision and the KT-1 date are added by their own slices. A change of either component, or no stored
 * fingerprint, makes the job append the listing's signal. It is never a source of visibility.
 *
 * @param visible           the public read would show the listing now
 * @param listingRowVersion the listing row's data version ({@code listings.row_version})
 */
public record PublicFingerprint(boolean visible, long listingRowVersion) {

    public PublicFingerprint {
        if (listingRowVersion < 0) {
            throw new IllegalArgumentException("a listing's data version is never negative");
        }
    }

    /** True when none is stored or a component differs from the stored fingerprint. */
    public boolean differsFrom(PublicFingerprint storedOrNull) {
        return storedOrNull == null || !equals(storedOrNull);
    }
}
