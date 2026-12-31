package vn.sunvibe.listing.core.application.usecase;

/**
 * Use Case - what a listing's event means for the public copies of its photos (listing-publish E06-S14 spec 5.3; ADR-013
 * decision 4, ADR-014 decision 6). Its one allowed caller is the outbox consumer adapter
 * {@code vn.sunvibe.integration.ListingPhotoCopyAdapter}; it is never exposed over HTTP.
 */
public interface ListingPhotoCopySignalUseCase {

    /**
     * Records an attempt for each photo the listing shows now that has no copy, and a removal for each copy whose photo it
     * no longer shows. It calls no store. A repeated call changes nothing.
     *
     * @throws vn.sunvibe.shared.transaction.ChangeInProgressException another change holds the listing for too long
     */
    void converge(String listingId);
}
