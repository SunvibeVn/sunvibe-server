package vn.sunvibe.listing.core.infrastructure.scheduling;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoCopyUseCase;

/**
 * The trigger of the due work on the public photo copies (listing-publish E06-S14 spec 5.4): the attempts whose lease has
 * ended, the passes that remove what never went live, and the alerts. Every instance triggers; each step is guarded in the
 * database.
 */
@Component
public class ListingPhotoCopyRemovalJob {

    private final ListingPhotoCopyUseCase copies;

    public ListingPhotoCopyRemovalJob(ListingPhotoCopyUseCase copies) {
        this.copies = copies;
    }

    public void run() {
        copies.runDueWork();
    }
}
