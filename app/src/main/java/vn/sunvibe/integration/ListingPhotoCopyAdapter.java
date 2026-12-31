package vn.sunvibe.integration;

import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import vn.sunvibe.listing.core.application.usecase.ListingPhotoCopySignalUseCase;
import vn.sunvibe.outbox.OutboxConsumer;
import vn.sunvibe.outbox.OutboxRetryPolicy;
import vn.sunvibe.shared.outbox.ListingChangedEvent;

/**
 * The consumer that brings the public copies of a listing's photos to what the listing shows (listing-publish E06-S14 spec
 * 5.3, 5.7; ADR-013 decision 4). The event may be about a photo that has to go, and a row does not say so, so each one has
 * the removal policy: retried every 5 minutes without a limit, with an alert on the first failure. Every failure goes out
 * of here. A row that is not the listing's event in its exact shape throws first, naming no value. Called on the outbox's
 * delivery thread with no transaction open; it calls no store.
 */
@Component
public class ListingPhotoCopyAdapter implements OutboxConsumer {

    /** The fixed name of this consumer, as the production subscription list writes it. */
    public static final String NAME = "listing-photo-copies";

    private static final Pattern ULID = Pattern.compile("^[0-9A-HJKMNP-TV-Z]{26}$");

    private final ListingPhotoCopySignalUseCase signals;

    public ListingPhotoCopyAdapter(ListingPhotoCopySignalUseCase signals) {
        this.signals = signals;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public OutboxRetryPolicy retryPolicy() {
        return OutboxRetryPolicy.REMOVAL;
    }

    @Override
    public void deliver(Delivery delivery) {
        signals.converge(listingOf(delivery, NAME, ListingChangedEvent.TYPE));
    }

    /** The listing a row is about; refuses every row that is not this event of a listing, with its id as all it carries. */
    static String listingOf(Delivery delivery, String consumer, String type) {
        if (!type.equals(delivery.eventType())) {
            throw new IllegalArgumentException(consumer + " receives only the event " + type);
        }
        if (!ListingChangedEvent.AGGREGATE_TYPE.equals(delivery.aggregateType())) {
            throw new IllegalArgumentException(consumer + " received a row whose aggregate is not a listing");
        }
        Map<String, String> payload = delivery.payload();
        if (payload == null || payload.size() != 1 || !payload.containsKey(ListingChangedEvent.LISTING_ID)) {
            throw new IllegalArgumentException(consumer + " received a payload other than the listing id");
        }
        String listingId = delivery.aggregateId();
        if (listingId == null || !ULID.matcher(listingId).matches()
                || !listingId.equals(payload.get(ListingChangedEvent.LISTING_ID))) {
            throw new IllegalArgumentException(consumer + " received an aggregate id that is not the payload's listing id");
        }
        return listingId;
    }
}
