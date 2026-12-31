package vn.sunvibe.listing.core.application.usecase;

/**
 * Use Case - taking away the public copies of a listing's photos that are no longer shown (listing-publish BR-5, BR-13;
 * E06-S14 spec 5.7; ADR-013 decision 7). Its one allowed caller is the outbox consumer adapter
 * {@code vn.sunvibe.integration.ListingPhotoRemovalAdapter}; it is never exposed over HTTP.
 */
public interface ListingPhotoRemovalUseCase {

    /**
     * Deletes the objects of the listing's copies that were public and have to go, drops their addresses from the edge and
     * asks for each address; when more copies are left than one call takes, the next event is appended. A repeated call does
     * no harm. No transaction may be open.
     *
     * @throws PhotoRemovalFailedException something is left, or is not shown to be gone: to be called again
     */
    void removeCopies(String listingId);
}
