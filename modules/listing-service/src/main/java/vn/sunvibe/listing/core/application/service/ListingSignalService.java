package vn.sunvibe.listing.core.application.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.listing.core.application.usecase.ListingSignalUseCase;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.shared.outbox.EventOutboxPort;
import vn.sunvibe.shared.outbox.ListingChangedEvent;

import java.util.List;

/**
 * Use Case Implementation - listing's answer to E05's event (listing-publish E06-S7 spec E06S7-D13; ADR-012 decision 6,
 * ADR-014 decision 6): one statement reads the ids of the unit's listings that have a publication row, in id order,
 * and each gets the listing event, due now, in this one read-write transaction. It records no archive (E06-S9). Before
 * its appends it deletes the stored public fingerprints of those listings (listing-publish E06-S7c spec E06S7c-D6), so the
 * listing job's next run signals each of them once more. A repeated delivery appends repeated signals, which the listing
 * event's consumers read as "read again". No log line names a listing or a unit.
 */
@Service
public class ListingSignalService implements ListingSignalUseCase {

    private final ListingDomainRepository listings;
    private final EventOutboxPort outbox;

    public ListingSignalService(ListingDomainRepository listings, EventOutboxPort outbox) {
        this.listings = listings;
        this.outbox = outbox;
    }

    @Override
    @Transactional
    public void signalUnit(String unitId) {
        List<String> ids = listings.findPublishedListingIds(unitId);
        // E06S7c-D6: the next run of the listing job compares against no fingerprint and signals each listing again
        listings.deleteFingerprints(ids);
        for (String listingId : ids) {
            outbox.append(ListingChangedEvent.now(listingId));
        }
    }
}
