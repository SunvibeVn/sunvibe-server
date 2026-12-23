package vn.sunvibe.listing.core.infrastructure.scheduling;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The turn of the photo run while its instance stops (listing-publish E06-S13 spec 5.9, SV-393). */
class ListingPhotoProcessingJobTest {

    /** The photo in hand ends; no other one of the queue is begun, in this turn or in one that comes later. */
    @Test
    void run_stoppedBetweenTwoPhotos_noFurtherPhoto() {
        AtomicInteger photos = new AtomicInteger();
        AtomicReference<ListingPhotoProcessingJob> itself = new AtomicReference<>();
        ListingPhotoProcessingJob job = new ListingPhotoProcessingJob(() -> {
            if (photos.incrementAndGet() == 2) {
                itself.get().stop();
            }
            return true;
        });
        itself.set(job);

        job.run();
        assertEquals(2, photos.get());

        job.run();
        assertEquals(2, photos.get());
    }
}
