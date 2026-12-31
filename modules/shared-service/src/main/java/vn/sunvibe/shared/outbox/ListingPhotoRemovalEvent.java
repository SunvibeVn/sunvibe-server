package vn.sunvibe.shared.outbox;

import java.util.Map;
import java.util.regex.Pattern;

/**
 * Public copies of a listing's photos have to go (listing-publish E06-S14 spec 5.7; ADR-013 decision 7). It carries the
 * listing id only; its consumer reads which copies are left to remove, so a late, lost or repeated event removes nothing
 * that is shown. It has no form with a due time: a removal does not wait (ADR-014 decision 2).
 */
public final class ListingPhotoRemovalEvent {

    public static final String TYPE = "listing.photo-removal";
    public static final int VERSION = 1;
    public static final String LISTING_ID = "listingId";
    public static final String SOURCE_MODULE = "listing";
    public static final String AGGREGATE_TYPE = "listing";

    private static final Pattern ULID = Pattern.compile("^[0-9A-HJKMNP-TV-Z]{26}$");

    private ListingPhotoRemovalEvent() {}

    /** The event, due now. */
    public static OutboxEvent now(String listingId) {
        if (listingId == null || !ULID.matcher(listingId).matches()) {
            throw new IllegalArgumentException("listingId must be a ULID");
        }
        return new OutboxEvent(TYPE, VERSION, SOURCE_MODULE, AGGREGATE_TYPE, listingId, Map.of(LISTING_ID, listingId),
                null);
    }
}
