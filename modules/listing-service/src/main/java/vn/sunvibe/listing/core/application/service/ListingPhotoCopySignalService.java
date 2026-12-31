package vn.sunvibe.listing.core.application.service;

import org.springframework.stereotype.Service;
import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoCopySignalUseCase;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository;
import vn.sunvibe.shared.time.AppClock;
import vn.sunvibe.shared.transaction.CommandTransaction;

import java.time.temporal.ChronoUnit;

/**
 * Use Case Implementation - the public copies of a listing after its event (listing-publish E06-S14 spec 5.3). Without a
 * public store there is nothing to make or to remove, and most listings have no photo, so both are answered before the
 * listing's row is locked. The rest runs in one command transaction: a row held for too long fails the delivery, and the
 * outbox delivers the event again (SV-472).
 */
@Service
public class ListingPhotoCopySignalService implements ListingPhotoCopySignalUseCase {

    private final ListingPhotoCopyDomainRepository copies;
    private final PhotoCopySteps steps;
    private final CommandTransaction transaction;
    private final PhotoPublicationSettings settings;

    public ListingPhotoCopySignalService(ListingPhotoCopyDomainRepository copies, PhotoCopySteps steps,
                                         CommandTransaction transaction, PhotoPublicationSettings settings) {
        this.copies = copies;
        this.steps = steps;
        this.transaction = transaction;
        this.settings = settings;
    }

    @Override
    public void converge(String listingId) {
        if (!settings.storeConfigured() || !copies.hasPhotoWork(listingId)) {
            return;
        }
        transaction.run("listing photo copy signal", () -> {
            steps.converge(listingId, AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS), null);
            return null;
        });
    }
}
