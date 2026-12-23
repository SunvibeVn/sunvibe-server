package vn.sunvibe.listing.core.application.usecase;

/**
 * Use Case Interface - what the processing of listing photos leaves behind (listing-publish E06-S12 spec 5.8). It has no
 * user: only its scheduled job calls it.
 */
public interface ListingPhotoSweepUseCase {

    /**
     * Ends the photos that waited too long for their processing and deletes the objects that no record names. It never
     * throws: a part that fails is logged, and the others run.
     */
    void sweep();
}
