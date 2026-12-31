package vn.sunvibe.listing.core.infrastructure.scheduling;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoCopyUseCase;

/**
 * The trigger of the attempts to copy a shown photo to the public store (listing-publish E06-S14 spec 5.1, 5.4). One turn
 * makes one attempt after the other while one is due, and ends after {@value #ATTEMPTS_PER_TURN} of them, so the scheduler
 * gets its turn. Two loops of every instance run it; each attempt is claimed in the database.
 */
@Component
public class ListingPhotoCopyJob {

    private static final int ATTEMPTS_PER_TURN = 50;

    private final ListingPhotoCopyUseCase copies;
    /** Set by the thread that shuts the instance down, read by the two that make the copies. */
    private volatile boolean stopped;

    public ListingPhotoCopyJob(ListingPhotoCopyUseCase copies) {
        this.copies = copies;
    }

    public void run() {
        int attempts = 0;
        while (!stopped && attempts < ATTEMPTS_PER_TURN && copies.copyNext()) {
            attempts++;
        }
    }

    /** The instance is stopping: no further attempt is begun, for good. Those in hand go on to their end. */
    public void stop() {
        stopped = true;
    }
}
