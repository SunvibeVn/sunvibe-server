package vn.sunvibe.listing.core.infrastructure.scheduling;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.usecase.ListingPublicPhotoSweepUseCase;

/**
 * The trigger of the public photo store's sweep (listing-publish E06-S14 spec 5.11), with the publication on or off. Every
 * instance triggers; two sweeps at once do each other no harm.
 */
@Component
public class ListingPublicPhotoSweepJob {

    private final ListingPublicPhotoSweepUseCase sweep;

    public ListingPublicPhotoSweepJob(ListingPublicPhotoSweepUseCase sweep) {
        this.sweep = sweep;
    }

    public void run() {
        sweep.sweep();
    }
}
