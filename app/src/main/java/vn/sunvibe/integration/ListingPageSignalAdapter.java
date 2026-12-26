package vn.sunvibe.integration;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import vn.sunvibe.listing.core.application.usecase.ListingPageFacts;
import vn.sunvibe.listing.core.application.usecase.ListingPageSignalUseCase;
import vn.sunvibe.outbox.OutboxConsumer;
import vn.sunvibe.outbox.OutboxRetryPolicy;
import vn.sunvibe.shared.outbox.ListingChangedEvent;
import vn.sunvibe.shared.outbox.ListingPagesRefreshEvent;

/**
 * The consumer that keeps the web app's stored listing pages true (listing-detail E07-S4 spec E07S4-D1 to D3; ADR-012
 * decision 6). For {@code listing.listing-changed} it drops the pages that name the listing before it reads anything about
 * it, so they go even when the listing cannot be read, and then, for a listing that is hidden and was live, asks for its
 * page and expects 404. For {@code listing.pages-refresh} it drops every stored listing page.
 *
 * <p>The event does not say whether the listing was hidden or only edited, so each row has the removal policy: retried
 * every 5 minutes without a limit, with an alert on the first failure. Whatever cannot be shown to be done throws. A row
 * that is not one of the two events in its exact shape throws first, naming no value, also while the signal is off; off,
 * every other row is done without a read or a call. Called on the outbox's delivery thread with no transaction open, and
 * none is opened here, so no connection is held during a call.
 */
@Component
public class ListingPageSignalAdapter implements OutboxConsumer {

    /** The fixed name of this consumer, as the production subscription list writes it. */
    public static final String NAME = "listing-page";

    private static final int NOT_FOUND = 404;
    private static final Pattern ULID = Pattern.compile("^[0-9A-HJKMNP-TV-Z]{26}$");

    private static final Logger log = LoggerFactory.getLogger(ListingPageSignalAdapter.class);

    private final ListingPageSignalUseCase signals;
    private final WebListingPagesAdapter pages;

    public ListingPageSignalAdapter(ListingPageSignalUseCase signals, WebListingPagesAdapter pages) {
        this.signals = signals;
        this.pages = pages;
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
        if (ListingPagesRefreshEvent.TYPE.equals(delivery.eventType())) {
            requireRefresh(delivery);
            if (pages.on()) {
                pages.drop(List.of("listings"));
            }
            return;
        }
        String listingId = listingOf(delivery);
        if (pages.on()) {
            signal(listingId);
        }
    }

    private void signal(String listingId) {
        Optional<String> code = signals.pageCode(listingId);
        if (code.isEmpty()) {
            // No page can be stored for it, and trying again would find nothing either
            log.warn("LISTING_PAGE_UNKNOWN_LISTING");
            return;
        }
        pages.drop(List.of("listing-" + code.get(), "listing-sitemap"));
        ListingPageFacts facts = signals.pageFacts(listingId);
        if (!facts.hiddenOnceLive()) {
            return;
        }
        int status = pages.pageStatus(facts.hiddenUrlWordsOrNull(), code.get());
        if (status == NOT_FOUND || signals.pageFacts(listingId).shown()) {
            return;
        }
        log.warn("LISTING_PAGE_STILL_SHOWN status={}", status);
        throw new IllegalStateException("the page of a hidden listing did not answer 404");
    }

    private static void requireRefresh(Delivery delivery) {
        if (!ListingPagesRefreshEvent.AGGREGATE_TYPE.equals(delivery.aggregateType())
                || !ListingPagesRefreshEvent.AGGREGATE_ID.equals(delivery.aggregateId())) {
            throw new IllegalArgumentException(NAME + " received a refresh whose aggregate is not all listing pages");
        }
        if (delivery.payload() == null || !delivery.payload().isEmpty()) {
            throw new IllegalArgumentException(NAME + " received a refresh whose payload is not empty");
        }
    }

    /** The listing a row is about; refuses every row that is not the listing's event. */
    private static String listingOf(Delivery delivery) {
        if (!ListingChangedEvent.TYPE.equals(delivery.eventType())) {
            throw new IllegalArgumentException(NAME + " receives only the listing event and the refresh of all pages");
        }
        if (!ListingChangedEvent.AGGREGATE_TYPE.equals(delivery.aggregateType())) {
            throw new IllegalArgumentException(NAME + " received a row whose aggregate is not a listing");
        }
        Map<String, String> payload = delivery.payload();
        if (payload == null || payload.size() != 1 || !payload.containsKey(ListingChangedEvent.LISTING_ID)) {
            throw new IllegalArgumentException(NAME + " received a payload other than the listing id");
        }
        String listingId = delivery.aggregateId();
        if (listingId == null || !ULID.matcher(listingId).matches()
                || !listingId.equals(payload.get(ListingChangedEvent.LISTING_ID))) {
            throw new IllegalArgumentException(NAME + " received an aggregate id that is not the payload's listing id");
        }
        return listingId;
    }
}
