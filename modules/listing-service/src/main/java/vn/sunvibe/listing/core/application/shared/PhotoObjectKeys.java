package vn.sunvibe.listing.core.application.shared;

import com.github.f4b6a3.ulid.Ulid;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository.StoredVariant;
import vn.sunvibe.media.common.VariantKind;

import java.time.Instant;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The keys of a listing photo's objects, in one place (listing-publish E06-S12 spec 5.6): the source in the quarantine
 * bucket, a processed copy in the media bucket. A key names no listing, unit, person or place. Read back, a key of any
 * other form gives nothing, so what somebody else wrote is never taken for a photo's.
 */
public final class PhotoObjectKeys {

    /** As the id generator writes them: upper case, the first character within the 48 bits of the time. */
    private static final String ID = "[0-7][0-9A-HJKMNP-TV-Z]{25}";
    private static final Pattern SOURCE = Pattern.compile("(" + ID + ")/(" + ID + ")");
    /** An attempt is counted from 1; nine digits always fit an int. */
    private static final Pattern VARIANT = Pattern.compile("(" + ID + ")/([1-9][0-9]{0,8})/(FULL|PREVIEW|THUMBNAIL)");

    private PhotoObjectKeys() {
    }

    /** What the upload of that claim wrote. */
    public static String source(String photoId, String claimToken) {
        return photoId + "/" + claimToken;
    }

    /** What that attempt of the photo's processing wrote. */
    public static String variant(String photoId, int attempt, VariantKind kind) {
        return photoId + "/" + attempt + "/" + kind.name();
    }

    public static Optional<SourceObject> sourceOf(String key) {
        return matched(SOURCE, key).map(parts -> new SourceObject(parts.group(1), parts.group(2)));
    }

    public static Optional<StoredVariant> variantOf(String key) {
        return matched(VARIANT, key).map(parts -> new StoredVariant(parts.group(1), Integer.parseInt(parts.group(2)),
                VariantKind.valueOf(parts.group(3))));
    }

    /** The smallest id of that millisecond: a list of keys that starts after it holds no photo created before. */
    public static String firstIdOf(Instant time) {
        return Ulid.min(time.toEpochMilli()).toString();
    }

    private static Optional<Matcher> matched(Pattern form, String key) {
        return Optional.ofNullable(key).map(form::matcher).filter(Matcher::matches);
    }

    /** A source: of which photo, written under which claim. */
    public record SourceObject(String photoId, String claimToken) {
    }
}
