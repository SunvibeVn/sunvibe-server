package vn.sunvibe.integration;

import org.springframework.stereotype.Component;

import vn.sunvibe.listing.core.application.usecase.ListingPhotoRemovalUseCase;
import vn.sunvibe.outbox.OutboxConsumer;
import vn.sunvibe.outbox.OutboxRetryPolicy;
import vn.sunvibe.shared.outbox.ListingPhotoRemovalEvent;

/**
 * The consumer that takes away the public copies of photos a listing no longer shows (listing-publish E06-S14 spec 5.7;
 * ADR-013 decision 7): retried every 5 minutes without a limit, with an alert on the first failure. A removal that is not
 * finished throws, and it goes out of here. A row that is not the removal event in its exact shape throws first, naming no
 * value. Called on the outbox's delivery thread with no transaction open, so no connection is held during a call.
 */
@Component
public class ListingPhotoRemovalAdapter implements OutboxConsumer {

    /** The fixed name of this consumer, as the production subscription list writes it. */
    public static final String NAME = "listing-photo-removal";

    private final ListingPhotoRemovalUseCase removals;

    public ListingPhotoRemovalAdapter(ListingPhotoRemovalUseCase removals) {
        this.removals = removals;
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
        removals.removeCopies(ListingPhotoCopyAdapter.listingOf(delivery, NAME, ListingPhotoRemovalEvent.TYPE));
    }
}
