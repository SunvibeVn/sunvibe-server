package vn.sunvibe.listing.core.application.shared.external.media;

import vn.sunvibe.media.common.VariantKind;

import java.util.Optional;

/**
 * Reads a processed file of a photo from the listing's private store, for its public copy (listing-publish E06-S14 spec
 * 5.4, 5.8). Beside the store of the staff read it has a store of its own, whose calls end inside the lease of an attempt.
 */
public interface PhotoVariantReadPort {

    /**
     * The whole file, in at most 10 seconds; empty when the store has no such object. At most one byte more than
     * {@code sizeBytes} is read, so a file longer than its row says shows as another length.
     *
     * @throws PhotoStoreUnavailableException the store failed or did not send the whole file in time
     * @throws IllegalArgumentException for the full size, which is never made public
     */
    Optional<byte[]> read(String photoId, int attempt, VariantKind kind, long sizeBytes);
}
