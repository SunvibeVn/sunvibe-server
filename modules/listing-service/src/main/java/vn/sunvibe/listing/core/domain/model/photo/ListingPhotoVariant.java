package vn.sunvibe.listing.core.domain.model.photo;

import vn.sunvibe.media.common.VariantKind;

import java.time.Instant;
import java.util.regex.Pattern;

/**
 * One of the three processed copies of a READY photo (listing-publish E06-S12 spec 5.1): of which attempt, with its hash,
 * size, dimensions and the version of the processor that made it. The rules are the CHECKs of
 * {@code listing_photo_variants}. The object's key follows from the photo, the attempt and the kind, so it is not held.
 */
public record ListingPhotoVariant(VariantKind kind, int attempt, String sha256, long sizeBytes, int width, int height,
                                  String processorVersion, Instant createdAt) {

    private static final Pattern SHA256 = Pattern.compile("^[0-9a-f]{64}$");
    private static final Pattern PROCESSOR_VERSION = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._:@/+-]{0,99}$");

    public ListingPhotoVariant {
        if (kind == null || sha256 == null || !SHA256.matcher(sha256).matches() || processorVersion == null
                || !PROCESSOR_VERSION.matcher(processorVersion).matches() || createdAt == null) {
            throw new IllegalArgumentException("a copy has its kind, hash, processor version and time");
        }
        if (attempt < 1 || sizeBytes < 1 || sizeBytes > kind.maxBytes() || width < 1 || height < 1) {
            throw new IllegalArgumentException("a copy has its attempt, a size within its kind's bound and dimensions");
        }
    }

    /** A hash never reaches a log through this text. */
    @Override
    public String toString() {
        return "ListingPhotoVariant[" + kind + ", attempt=" + attempt + "]";
    }
}
