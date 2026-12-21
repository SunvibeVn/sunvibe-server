package vn.sunvibe.listing.core.infrastructure.scheduling;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoSweepUseCase;

/**
 * The trigger of the listing photos' sweep (listing-publish E06-S12 spec 5.8, 5.9), with their processing on or off. Every
 * instance triggers; two sweeps at once do each other no harm.
 */
@Component
public class ListingPhotoSweepJob {

    private final ListingPhotoSweepUseCase sweep;

    public ListingPhotoSweepJob(ListingPhotoSweepUseCase sweep) {
        this.sweep = sweep;
    }

    public void run() {
        sweep.sweep();
    }
}
