package vn.sunvibe.listing.core.application.usecase;

import java.util.Optional;

/**
 * Use Case - what the web app's page signal needs to know of a listing (listing-detail E07-S4 spec E07S4-D2, D3; ADR-012
 * decision 6). Its one allowed caller is the outbox consumer adapter
 * {@code vn.sunvibe.integration.ListingPageSignalAdapter}; it is never exposed over HTTP, since it tells a hidden listing
 * from an unknown one, and an ArchUnit rule holds that. The caller holds no transaction: each read has its own.
 */
public interface ListingPageSignalUseCase {

    /** The public code of the listing, whatever its state, or empty when no listing has the id. */
    Optional<String> pageCode(String listingId);

    /**
     * Whether the listing is shown now, by the answer of {@link ListingPublicQueryUseCase#publicListing}, and for a hidden
     * one that was live the URL words of its live revision, built as that answer builds them; a ward the catalog no longer
     * holds is left out of them. An id no listing has reads as never live.
     *
     * @throws RuntimeException whatever the public read or another read throws but the one "not found": never caught, so
     *                          a listing whose facts cannot be read is not taken for hidden
     */
    ListingPageFacts pageFacts(String listingId);
}
