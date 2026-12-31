package vn.sunvibe.listing.core.application.usecase;

/**
 * Use Case - the public copies of listing photos that have to be made, and those that were abandoned (listing-publish BR-5,
 * BR-13; E06-S14 spec 3.2 to 3.4, 5.4). It has no user: only the listing's own scheduled jobs call it.
 */
public interface ListingPhotoCopyUseCase {

    /** Makes one copy that is due, to its end; false when none is due or photo publication is off. */
    boolean copyNext();

    /**
     * One turn of the work that needs no signal: attempts whose worker died, the removal of abandoned ones, and the alerts
     * for photos that could not be copied and for a sweep that does not finish. It goes on with publication off.
     */
    void runDueWork();
}
