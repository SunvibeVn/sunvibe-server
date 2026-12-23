package vn.sunvibe.listing.core.application.shared;

import com.github.f4b6a3.ulid.Ulid;
import com.github.f4b6a3.ulid.UlidCreator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys.SourceObject;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository.StoredVariant;
import vn.sunvibe.media.common.VariantKind;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The keys of a photo's objects, there and back (listing-publish E06-S12 spec 5.6). */
class PhotoObjectKeysTest {

    private static final String PHOTO = "01JF0000000000000000000001";
    private static final String TOKEN = "01JF0000000000000000000002";

    @Test
    void sourceAndVariant_thereAndBack_sameParts() {
        String source = PhotoObjectKeys.source(PHOTO, TOKEN);
        assertEquals(PHOTO + "/" + TOKEN, source);
        assertEquals(Optional.of(new SourceObject(PHOTO, TOKEN)), PhotoObjectKeys.sourceOf(source));

        for (VariantKind kind : VariantKind.values()) {
            String variant = PhotoObjectKeys.variant(PHOTO, 12, kind);
            assertEquals(PHOTO + "/12/" + kind.name(), variant);
            assertEquals(Optional.of(new StoredVariant(PHOTO, 12, kind)), PhotoObjectKeys.variantOf(variant));
        }
    }

    /** A key of another form belongs to somebody else: survey's sources, the store's own probe keys, anything unknown. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
            "",
            "quarantine/" + PHOTO + "/1",
            "media/" + PHOTO + "/1/FULL",
            "quarantine/health/" + PHOTO,
            "health/" + PHOTO,
            "01jf0000000000000000000001/" + TOKEN,
            "01jf0000000000000000000001/1/FULL",
            "81JF0000000000000000000001/" + TOKEN,
            PHOTO + "/1/ORIGINAL",
            PHOTO + "/1/full",
            PHOTO + "/0/FULL",
            PHOTO + "/01/FULL",
            PHOTO + "/-1/FULL",
            PHOTO + "/99999999999/FULL",
            PHOTO + "/1/FULL/",
            PHOTO + "/1/FULL\n",
            PHOTO + "/" + TOKEN + "/",
            PHOTO + "/" + TOKEN + "\n",
            "/" + PHOTO + "/" + TOKEN,
            PHOTO})
    void sourceOfAndVariantOf_foreignKeys_empty(String key) {
        assertEquals(Optional.empty(), PhotoObjectKeys.sourceOf(key));
        assertEquals(Optional.empty(), PhotoObjectKeys.variantOf(key));
    }

    @Test
    void sourceOfAndVariantOf_keyOfTheOtherForm_empty() {
        assertEquals(Optional.empty(), PhotoObjectKeys.variantOf(PhotoObjectKeys.source(PHOTO, TOKEN)));
        assertEquals(Optional.empty(), PhotoObjectKeys.sourceOf(PhotoObjectKeys.variant(PHOTO, 1, VariantKind.FULL)));
    }

    @Test
    void firstIdOf_time_beforeEveryIdOfThatMillisecond() {
        Instant time = Instant.parse("2026-12-21T03:00:00.123456Z");

        String first = PhotoObjectKeys.firstIdOf(time);

        assertEquals(26, first.length());
        assertTrue(first.compareTo(UlidCreator.getUlid(time.toEpochMilli()).toString()) <= 0);
        assertTrue(first.compareTo(Ulid.max(time.toEpochMilli() - 1).toString()) > 0, "no id of the time before");
    }
}
