package vn.sunvibe.listing.core.application.usecase;

/**
 * Use Case - the sweep of the public photo store (listing-publish BR-5, BR-13; E06-S14 spec 5.11; ADR-013 decision 7 and its
 * amendment, points 3 and 7). Its one allowed caller is {@code ListingPublicPhotoSweepJob}; it is never exposed over HTTP.
 */
public interface ListingPublicPhotoSweepUseCase {

    /**
     * Goes through every object of the store once and takes away what no live copy and no running attempt explains; while
     * publication is off, every listing that still has such a copy is brought to none first. It throws nothing: a run that
     * could not go on says so in the log, and the next one finds the same objects again. No transaction may be open.
     */
    void sweep();
}
