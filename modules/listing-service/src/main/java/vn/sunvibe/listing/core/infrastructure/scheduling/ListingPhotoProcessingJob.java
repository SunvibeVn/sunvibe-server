package vn.sunvibe.listing.core.infrastructure.scheduling;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoProcessingUseCase;

/**
 * The trigger of the listing photos' processing (listing-publish E06-S12 spec 5.9). One turn works on one photo after the
 * other while there is work, and ends after {@value #RUNS_PER_TURN} of them, so the scheduler gets its turn. Every
 * instance triggers; the run claims its photo in the database.
 */
@Component
public class ListingPhotoProcessingJob {

    private static final int RUNS_PER_TURN = 50;

    private final ListingPhotoProcessingUseCase processing;

    public ListingPhotoProcessingJob(ListingPhotoProcessingUseCase processing) {
        this.processing = processing;
    }

    public void run() {
        int runs = 0;
        while (runs < RUNS_PER_TURN && processing.processNext()) {
            runs++;
        }
    }
}
