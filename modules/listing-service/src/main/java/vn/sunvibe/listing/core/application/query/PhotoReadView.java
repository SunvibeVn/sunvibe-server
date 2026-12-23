package vn.sunvibe.listing.core.application.query;

import vn.sunvibe.listing.core.application.shared.PhotoReadSlots;
import vn.sunvibe.listing.core.application.shared.external.media.OpenedPhotoVariant;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;

/**
 * An image that is being read (ADR-011 decision 2; listing-publish E06-S13 spec 5.3, 5.6): its bytes from the store, how
 * many there are, how long a read may stand still and until when it may run. Whoever opened it closes it, which ends the
 * stream and gives the place of the read back.
 */
public final class PhotoReadView implements AutoCloseable {

    private final String photoId;
    private final OpenedPhotoVariant opened;
    private final Duration noProgressLimit;
    private final Instant deadline;
    private final PhotoReadSlots.Slot slot;
    private boolean aborted;
    private boolean closed;

    public PhotoReadView(String photoId, OpenedPhotoVariant opened, Duration noProgressLimit, Instant deadline,
                         PhotoReadSlots.Slot slot) {
        this.photoId = photoId;
        this.opened = opened;
        this.noProgressLimit = noProgressLimit;
        this.deadline = deadline;
        this.slot = slot;
    }

    public String photoId() {
        return photoId;
    }

    public InputStream content() {
        return opened.content();
    }

    public long length() {
        return opened.length();
    }

    public Duration noProgressLimit() {
        return noProgressLimit;
    }

    public Instant deadline() {
        return deadline;
    }

    /**
     * Ends the stream of the store at once, from any thread. The place of the read stays taken until {@link #close}: a
     * thread that still writes to a slow client counts on.
     */
    public synchronized void abort() {
        if (closed || aborted) {
            return;
        }
        aborted = true;
        opened.abort().run();
    }

    /** The first call counts, the others change nothing. */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            opened.content().close();
        } catch (IOException e) {
            // the stream is gone either way
        } finally {
            slot.close();
        }
    }

    /** Neither the bytes nor where they lie. */
    @Override
    public String toString() {
        return "PhotoReadView[" + photoId + ", " + opened.length() + " bytes]";
    }
}
