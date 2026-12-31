package vn.sunvibe.listing.core.domain.policy.photo;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.domain.model.photo.PhotoDisplayScope;
import vn.sunvibe.listing.core.domain.model.photo.ShownPhoto;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Which photos are shown, which one is the cover and the KT-4 date (listing-publish BR-5; E06-S14 spec 3.1). */
class PhotoDisplayPolicyTest {

    private static final PhotoDisplayScope BOTH = new PhotoDisplayScope(true, true);
    private static final PhotoDisplayScope INTERIOR = new PhotoDisplayScope(true, false);
    private static final PhotoDisplayScope EXTERIOR = new PhotoDisplayScope(false, true);
    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
    private static final String CAPTION = "Phòng ngủ nhìn ra vườn";

    private static final List<ShownPhoto> THREE = List.of(
            photo("street", SpaceLabel.EXTERIOR, false),
            photo("bedroom", SpaceLabel.BEDROOM, false),
            photo("kitchen", SpaceLabel.KITCHEN, true));

    @Test
    void shown_eachScope_onlyItsLabelsInOrder() {
        assertEquals(List.of("street", "bedroom", "kitchen"), refs(PhotoDisplayPolicy.shown(THREE, BOTH)));
        assertEquals(List.of("bedroom", "kitchen"), refs(PhotoDisplayPolicy.shown(THREE, INTERIOR)));
        assertEquals(List.of("street"), refs(PhotoDisplayPolicy.shown(THREE, EXTERIOR)));
        assertEquals(List.of(), PhotoDisplayPolicy.shown(THREE, PhotoDisplayScope.NONE));
    }

    @Test
    void shown_coverCovered_staysTheOnlyCover() {
        assertEquals(List.of("kitchen"), covers(PhotoDisplayPolicy.shown(THREE, BOTH)));
        assertEquals(List.of("kitchen"), covers(PhotoDisplayPolicy.shown(THREE, INTERIOR)));
    }

    @Test
    void shown_coverNotCovered_firstShownIsTheCover() {
        List<ShownPhoto> streetIsCover = List.of(
                photo("bedroom", SpaceLabel.BEDROOM, false),
                photo("street", SpaceLabel.EXTERIOR, true),
                photo("kitchen", SpaceLabel.KITCHEN, false));

        assertEquals(List.of("bedroom"), covers(PhotoDisplayPolicy.shown(streetIsCover, INTERIOR)));
        assertEquals(List.of("street"), covers(PhotoDisplayPolicy.shown(streetIsCover, BOTH)));
    }

    @Test
    void shown_noCoverChosen_firstIsTheCover() {
        List<ShownPhoto> noCover = List.of(
                photo("bedroom", SpaceLabel.BEDROOM, false), photo("kitchen", SpaceLabel.KITCHEN, false));

        assertEquals(List.of("bedroom"), covers(PhotoDisplayPolicy.shown(noCover, BOTH)));
    }

    /** Nothing but the cover changes on the way: the caption and the day are the photo's. */
    @Test
    void shown_newCover_restOfThePhotoStays() {
        ShownPhoto bedroom = photo("bedroom", SpaceLabel.BEDROOM, false);

        assertEquals(List.of(new ShownPhoto("bedroom", SpaceLabel.BEDROOM, true, CAPTION, DAY)),
                PhotoDisplayPolicy.shown(List.of(bedroom), INTERIOR));
    }

    /** The hidden photo has the earliest day of the three, and the visitor is not told of it. */
    @Test
    void takenOnOrNull_shownPhotosOnly_earliestDay() {
        List<ShownPhoto> photos = List.of(
                new ShownPhoto("street", SpaceLabel.EXTERIOR, false, null, DAY.minusDays(30)),
                new ShownPhoto("bedroom", SpaceLabel.BEDROOM, true, null, DAY),
                new ShownPhoto("kitchen", SpaceLabel.KITCHEN, false, null, DAY.minusDays(2)));

        assertEquals(DAY.minusDays(2), PhotoDisplayPolicy.takenOnOrNull(PhotoDisplayPolicy.shown(photos, INTERIOR)));
        assertEquals(DAY.minusDays(30), PhotoDisplayPolicy.takenOnOrNull(PhotoDisplayPolicy.shown(photos, BOTH)));
    }

    @Test
    void takenOnOrNull_noPhoto_null() {
        assertNull(PhotoDisplayPolicy.takenOnOrNull(List.of()));
    }

    /** SV-388 item 4: a caption never reaches a log through this text. */
    @Test
    void toString_caption_notInIt() {
        assertFalse(photo("bedroom", SpaceLabel.BEDROOM, true).toString().contains(CAPTION));
    }

    private static ShownPhoto photo(String ref, SpaceLabel label, boolean cover) {
        return new ShownPhoto(ref, label, cover, CAPTION, DAY);
    }

    private static List<String> refs(List<ShownPhoto> photos) {
        return photos.stream().map(ShownPhoto::ref).toList();
    }

    private static List<String> covers(List<ShownPhoto> photos) {
        return photos.stream().filter(ShownPhoto::cover).map(ShownPhoto::ref).toList();
    }
}
