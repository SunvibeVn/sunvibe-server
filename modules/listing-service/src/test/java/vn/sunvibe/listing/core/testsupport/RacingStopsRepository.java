package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.listing.core.domain.repository.OpenStops;

import java.util.Optional;

/**
 * The in-memory listings with a concurrent command between two reads of the command under test (listing-publish E06-S8
 * spec ST-19; plan E06S8-P7): right after the read named by {@link After} answers, the race runs once, so it commits its
 * state, record and version + 1 to this same store before the command's next read. The race is another stop command of
 * the same service; its own reads do not race again.
 */
public class RacingStopsRepository extends InMemoryListingRepository {

    /** The read after which the race commits. */
    public enum After {
        OPEN_STOPS,
        ROW,
        WORKING_SET
    }

    private final After moment;
    private final Runnable race;
    private boolean raced;

    public RacingStopsRepository(After moment, Runnable race) {
        this.moment = moment;
        this.race = race;
    }

    /** True once the race ran. */
    public boolean raced() {
        return raced;
    }

    @Override
    public OpenStops findOpenStops(String listingId) {
        OpenStops answer = super.findOpenStops(listingId);
        raceAfter(After.OPEN_STOPS);
        return answer;
    }

    @Override
    public Optional<ListingRow> findRow(String listingId) {
        Optional<ListingRow> answer = super.findRow(listingId);
        raceAfter(After.ROW);
        return answer;
    }

    @Override
    public Optional<Listing> findForPutLive(String listingId, Integer targetRevisionNoOrNull) {
        Optional<Listing> answer = super.findForPutLive(listingId, targetRevisionNoOrNull);
        raceAfter(After.WORKING_SET);
        return answer;
    }

    private void raceAfter(After read) {
        if (read == moment && !raced) {
            raced = true;
            race.run();
        }
    }
}
