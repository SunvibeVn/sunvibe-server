package vn.sunvibe.listing.core.application.shared;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.sunvibe.media.processor.ImageNormalizer;
import vn.sunvibe.media.scan.MalwareScanner;
import vn.sunvibe.media.store.MediaObjectStore;

/**
 * The listing's own store, scanner and processor for the run that checks a photo and for the sweep (listing-publish
 * E06-S12 spec 5.6). This holder is the bean and none of the three is: survey injects each of these types, and an
 * instance of listing's must not reach it (ADR-013 decision 2). While processing is off it has the store only, which the
 * sweep needs.
 */
public final class ListingPhotoClients implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ListingPhotoClients.class);

    private final MediaObjectStore store;
    private final MalwareScanner scannerOrNull;
    private final ImageNormalizer normalizerOrNull;

    public ListingPhotoClients(MediaObjectStore store, MalwareScanner scannerOrNull,
                               ImageNormalizer normalizerOrNull) {
        this.store = store;
        this.scannerOrNull = scannerOrNull;
        this.normalizerOrNull = normalizerOrNull;
    }

    public MediaObjectStore store() {
        return store;
    }

    public MalwareScanner scanner() {
        if (scannerOrNull == null) {
            throw new IllegalStateException("no scanner: the processing of listing photos is off");
        }
        return scannerOrNull;
    }

    public ImageNormalizer normalizer() {
        if (normalizerOrNull == null) {
            throw new IllegalStateException("no processor: the processing of listing photos is off");
        }
        return normalizerOrNull;
    }

    /** Whether a photo can be checked at all: a scanner and a processor are there. */
    public boolean canProcess() {
        return scannerOrNull != null && normalizerOrNull != null;
    }

    /** Ends the store's clients at shutdown; Spring calls it because the holder is the bean, not the store. */
    @Override
    public void close() {
        if (store instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                log.warn("The store of the listing photos' processing could not be closed ({})",
                        e.getClass().getSimpleName());
            }
        }
    }
}
