package vn.sunvibe.listing.core.application.shared;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/**
 * When this instance last finished a sweep of the public photo store (listing-publish E06-S14 spec 5.11). The sweep writes
 * it and the due work reads it, each on a thread of its own, so a sweep that never comes back is noticed too. Until the
 * first one has finished, the time counts from the start.
 */
public final class PublicPhotoSweepTimes {

    private final AtomicReference<Instant> countedFrom;

    public PublicPhotoSweepTimes(Instant startedAt) {
        this.countedFrom = new AtomicReference<>(startedAt);
    }

    public void finished(Instant at) {
        countedFrom.set(at);
    }

    public Instant countedFrom() {
        return countedFrom.get();
    }
}
