package vn.sunvibe.listing.core.application.shared;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException.Reason;
import vn.sunvibe.listing.core.application.shared.external.property.UnitPlacementFacts;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoRepository;
import vn.sunvibe.listing.core.testsupport.PhotoFixtures;
import vn.sunvibe.listing.core.testsupport.StubUnitInventoryPort;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.SHA256;

/**
 * The third question about a file (listing-publish BR-5; E06-S13 spec 3.5, 5.2): the bytes of a photo that may not be used
 * again are refused, after the survey photo and the other property, so the answer speaks only of the caller's own
 * property. {@link ListingPhotoDuplicatesTest} holds the first two.
 */
class ListingPhotoDuplicatesMarkedPhotoTest {

    private static final String OTHER_UNIT = "01OTHERUNIT";
    private static final Instant CREATED = Instant.parse("2026-12-01T03:00:00Z");

    private final StubUnitInventoryPort units = new StubUnitInventoryPort();
    private final InMemoryListingPhotoRepository photos = new InMemoryListingPhotoRepository();
    private boolean surveyPhoto;
    private final ListingPhotoDuplicates duplicates =
            new ListingPhotoDuplicates(photos, sha256 -> surveyPhoto, units);

    @BeforeEach
    void oneProperty() {
        photos.unitOf(PhotoFixtures.OTHER_LISTING, OTHER_UNIT);
        placed(PhotoFixtures.UNIT, "01PROPERTY");
        placed(OTHER_UNIT, "01PROPERTY");
    }

    @Test
    void reason_markedBytes_notReusableAfterTheOtherTwo() {
        ListingPhoto marked = PhotoFixtures.receivedElsewhere(1, CREATED);
        photos.put(marked, PhotoFixtures.member(marked));
        assertTrue(photos.bar(marked.id(), PhotoFixtures.SALE, CREATED));

        assertEquals(Optional.of(Reason.PHOTO_NOT_REUSABLE), reason(SHA256));
        assertEquals(List.of("bar " + marked.id(), "isContentBarred"), photos.markCalls());

        placed(OTHER_UNIT, "01OTHERPROPERTY");
        assertEquals(Optional.of(Reason.PHOTO_SAME_AS_OTHER_PROPERTY), reason(SHA256));
        surveyPhoto = true;
        assertEquals(Optional.of(Reason.PHOTO_SAME_AS_SURVEY), reason(SHA256));
        assertEquals(List.of("bar " + marked.id(), "isContentBarred"), photos.markCalls());
    }

    /** Neither the same bytes without the mark nor a mark on other bytes stops a file. */
    @Test
    void reason_unmarkedSameProperty_none() {
        ListingPhoto unmarked = PhotoFixtures.receivedElsewhere(1, CREATED);
        photos.put(unmarked, PhotoFixtures.member(unmarked));

        assertEquals(Optional.empty(), reason(SHA256));

        assertTrue(photos.bar(unmarked.id(), PhotoFixtures.SALE, CREATED));
        assertEquals(Optional.empty(), reason("b".repeat(64)));
    }

    private Optional<Reason> reason(String contentSha256) {
        return duplicates.reasonAgainst(PhotoFixtures.UNIT, contentSha256);
    }

    private void placed(String unitId, String propertyId) {
        units.placement(new UnitPlacementFacts(unitId, null, propertyId));
    }
}
