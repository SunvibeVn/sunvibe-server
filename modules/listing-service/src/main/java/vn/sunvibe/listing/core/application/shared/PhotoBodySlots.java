package vn.sunvibe.listing.core.application.shared;

import org.springframework.stereotype.Component;

import java.util.concurrent.Semaphore;

/**
 * The photo bodies this instance takes at a time (listing-publish E06-S11 spec 5.6, {@code bodies-per-instance}). A
 * slot is taken before the claim and never waited for; the caller releases it in {@code finally}, and only when
 * {@link #tryAcquire} answered true. The limit per uploader is their live claims, not a slot.
 */
@Component
public class PhotoBodySlots {

    private final Semaphore slots;

    public PhotoBodySlots(ListingPhotoSettings settings) {
        this.slots = new Semaphore(settings.bodiesPerInstance());
    }

    /** Whether a slot was free; it is then the caller's to release. */
    public boolean tryAcquire() {
        return slots.tryAcquire();
    }

    public void release() {
        slots.release();
    }
}
