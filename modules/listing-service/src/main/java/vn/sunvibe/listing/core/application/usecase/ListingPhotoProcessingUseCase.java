package vn.sunvibe.listing.core.application.usecase;

/**
 * Use Case - the scan and the processing of received listing photos (listing-publish US-3 AC-5, listing BR-9; E06-S12
 * spec 3.2, 5.6). It has no user: only the listing's own scheduled job calls it.
 */
public interface ListingPhotoProcessingUseCase {

    /** Takes one photo that waits and ends it or leaves it for a later try; whether there was one to take. */
    boolean processNext();
}
