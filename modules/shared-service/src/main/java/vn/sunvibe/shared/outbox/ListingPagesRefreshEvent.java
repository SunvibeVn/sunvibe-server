package vn.sunvibe.shared.outbox;

import java.util.Map;

/**
 * Every page the web app has stored of a listing is to be made again (listing-detail E07-S4 spec 5.3, E07S4-D10). It is
 * about no single listing, so its aggregate id is a fixed word and its payload empty. No command appends it: an operator
 * writes its row with {@code scripts/ops/listing-page-refresh-all.sql}, which a test holds equal to the row of this event.
 */
public final class ListingPagesRefreshEvent {

    public static final String TYPE = "listing.pages-refresh";
    public static final int VERSION = 1;
    public static final String SOURCE_MODULE = "listing";
    public static final String AGGREGATE_TYPE = "listing_pages";
    public static final String AGGREGATE_ID = "all";

    private ListingPagesRefreshEvent() {}

    /** The event, due now. */
    public static OutboxEvent now() {
        return new OutboxEvent(TYPE, VERSION, SOURCE_MODULE, AGGREGATE_TYPE, AGGREGATE_ID, Map.of(), null);
    }
}
