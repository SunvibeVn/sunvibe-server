package vn.sunvibe.listing.core.application.service;

import org.springframework.stereotype.Service;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.shared.external.property.WardCatalogPort;
import vn.sunvibe.listing.core.application.shared.external.property.WardFacts;
import vn.sunvibe.listing.core.application.usecase.ListingPageFacts;
import vn.sunvibe.listing.core.application.usecase.ListingPageSignalUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingPublicQueryUseCase;
import vn.sunvibe.listing.core.domain.model.listing.ListingUrlWords;
import vn.sunvibe.listing.core.domain.model.listing.UnitSnapshot;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;

import java.util.Optional;

/**
 * Use Case Implementation - what the page signal asks of listing (listing-detail E07-S4 spec E07S4-D3). It opens no
 * transaction on purpose: "shown" is the public read's own answer in its own transaction, and the consumer that calls
 * this makes HTTP calls between the reads, so nothing may span them. The words of a hidden listing come from the unit
 * snapshot of its live revision, which a pause, a takedown and an archive keep while they delete the publication row.
 */
@Service
public class ListingPageSignalService implements ListingPageSignalUseCase {

    private final ListingDomainRepository listings;
    private final ListingPublicQueryUseCase publicListings;
    private final WardCatalogPort wards;

    public ListingPageSignalService(ListingDomainRepository listings, ListingPublicQueryUseCase publicListings,
                                    WardCatalogPort wards) {
        this.listings = listings;
        this.publicListings = publicListings;
        this.wards = wards;
    }

    @Override
    public Optional<String> pageCode(String listingId) {
        return listings.findRow(listingId).map(row -> row.code().value());
    }

    @Override
    public ListingPageFacts pageFacts(String listingId) {
        Optional<String> code = pageCode(listingId);
        if (code.isEmpty()) {
            return ListingPageFacts.neverLive();
        }
        try {
            publicListings.publicListing(code.get());
            return ListingPageFacts.shownNow();
        } catch (ListingNotFoundException hidden) {
            return listings.findLiveUnitSnapshot(listingId)
                    .map(unit -> ListingPageFacts.hiddenOnceLive(wordsOf(unit)))
                    .orElseGet(ListingPageFacts::neverLive);
        }
    }

    /** The words the public answer builds, without the ward when the catalog does not hold it: the code decides the 404. */
    private String wordsOf(UnitSnapshot unit) {
        WardFacts ward = unit.wardCodeOrNull() == null ? null : wards.ward(unit.wardCodeOrNull()).orElse(null);
        return ListingUrlWords.of(unit.assetTypeOrNull(), unit.bedrooms(), ward == null ? null : ward.wardType(),
                ward == null ? null : ward.wardName()).value();
    }
}
