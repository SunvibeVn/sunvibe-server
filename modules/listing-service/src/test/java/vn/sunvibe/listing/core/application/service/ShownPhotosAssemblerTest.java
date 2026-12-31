package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.query.ListingPublicPhotoView;
import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.domain.model.photo.PhotoDisplayScope;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoCopyRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoRepository;
import vn.sunvibe.listing.core.testsupport.ReadyPhotos;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static vn.sunvibe.listing.core.testsupport.ReadyPhotos.PREVIEW_WIDTH;
import static vn.sunvibe.listing.core.testsupport.ReadyPhotos.THUMBNAIL_WIDTH;
import static vn.sunvibe.listing.core.testsupport.ReadyPhotos.caption;
import static vn.sunvibe.listing.core.testsupport.ReadyPhotos.capturedOn;
import static vn.sunvibe.listing.core.testsupport.ReadyPhotos.imageId;
import static vn.sunvibe.listing.core.testsupport.ReadyPhotos.photoId;
import static vn.sunvibe.listing.core.testsupport.ReadyPhotos.previewHeight;
import static vn.sunvibe.listing.core.testsupport.ReadyPhotos.thumbnailHeight;

/**
 * The photos the public answer about a listing shows (listing-publish E06-S14 spec 5.6; BR-5, BR-14): the image rows of its
 * publication whose space the permission covers now, with one cover and the earliest day; no read when none could show.
 */
class ShownPhotosAssemblerTest {

    static final PhotoPublicationSettings ON = new PhotoPublicationSettings(true, true);

    private static final String LISTING = "01JFQ9P0000000000000000001";
    private static final PhotoDisplayScope BOTH = new PhotoDisplayScope(true, true);
    private static final PhotoDisplayScope INTERIOR = new PhotoDisplayScope(true, false);
    private static final PhotoDisplayScope EXTERIOR = new PhotoDisplayScope(false, true);
    private static final String READ = "findPublicPhotos";

    private final InMemoryListingPhotoRepository photos = new InMemoryListingPhotoRepository();
    private final InMemoryListingPhotoCopyRepository copies = new InMemoryListingPhotoCopyRepository(photos);
    private final ReadyPhotos ready = new ReadyPhotos(LISTING, photos, copies);

    /** For the tests of the readers that show no photo: publication off, no photo. */
    static ShownPhotosAssembler noPhoto() {
        return new ShownPhotosAssembler(new InMemoryListingPhotoCopyRepository(new InMemoryListingPhotoRepository()),
                PhotoPublicationSettings.OFF);
    }

    /** The view of the photo's public copy as {@link ReadyPhotos} stores it. */
    static ListingPublicPhotoView view(int number, boolean cover) {
        return new ListingPublicPhotoView(imageId(number), PREVIEW_WIDTH, previewHeight(number), THUMBNAIL_WIDTH,
                thumbnailHeight(number), cover, caption(number));
    }

    /** SV-524: the two items of the permission are independent, and the day is that of the photos shown (KT-4). */
    @Test
    void shownPhotos_eachScope_onlyItsLabels() {
        publication();
        ShownPhotosAssembler assembler = new ShownPhotosAssembler(copies, ON);

        assertAll(
                () -> assertEquals(new ShownPhotosAssembler.Shown(List.of(view(2, false), view(3, true), view(4, false)),
                        capturedOn(2)), assembler.shownPhotos(LISTING, BOTH)),
                () -> assertEquals(new ShownPhotosAssembler.Shown(List.of(view(3, true), view(4, false)), capturedOn(3)),
                        assembler.shownPhotos(LISTING, INTERIOR)),
                () -> assertEquals(new ShownPhotosAssembler.Shown(List.of(view(2, true)), capturedOn(2)),
                        assembler.shownPhotos(LISTING, EXTERIOR)));
    }

    /** With the switch off or no item given, no photo can show, so the read costs no statement. */
    @Test
    void shownPhotos_publicationOffOrScopeNone_noRead() {
        publication();
        int before = copies.calls().size();

        assertAll(
                () -> assertEquals(ShownPhotosAssembler.Shown.NONE,
                        new ShownPhotosAssembler(copies, PhotoPublicationSettings.OFF).shownPhotos(LISTING, BOTH)),
                () -> assertEquals(ShownPhotosAssembler.Shown.NONE,
                        new ShownPhotosAssembler(copies, new PhotoPublicationSettings(false, true))
                                .shownPhotos(LISTING, BOTH)),
                () -> assertEquals(ShownPhotosAssembler.Shown.NONE,
                        new ShownPhotosAssembler(copies, ON).shownPhotos(LISTING, PhotoDisplayScope.NONE)));
        assertEquals(List.of(), copies.calls().subList(before, copies.calls().size()));

        new ShownPhotosAssembler(copies, ON).shownPhotos(LISTING, BOTH);
        assertEquals(List.of(READ), copies.calls().subList(before, copies.calls().size()), "one read otherwise");
    }

    @Test
    void shownPhotos_coverHidden_firstShownIsTheCover() {
        ready.in(1, 2, SpaceLabel.BEDROOM, true);
        ready.in(1, 3, SpaceLabel.EXTERIOR, false);
        ready.in(1, 4, SpaceLabel.EXTERIOR, false);
        ready.live(1, 2, 3, 4);

        assertEquals(List.of(view(3, true), view(4, false)),
                new ShownPhotosAssembler(copies, ON).shownPhotos(LISTING, EXTERIOR).photos());
    }

    /** Spec 3.6: a mark set while the copy is public takes nothing from the page; the read does not ask for it. */
    @Test
    void shownPhotos_markedPhotoWithARow_stays() {
        publication();
        photos.bar(photoId(3), "01REVIEWER", ReadyPhotos.CREATED.plusSeconds(600));

        assertEquals(List.of(view(3, true), view(4, false)),
                new ShownPhotosAssembler(copies, ON).shownPhotos(LISTING, INTERIOR).photos());
    }

    /** Photo 2 of the outside, photo 3 of the bedroom as the cover, photo 4 of the kitchen. */
    private void publication() {
        ready.in(1, 2, SpaceLabel.EXTERIOR, false);
        ready.in(1, 3, SpaceLabel.BEDROOM, true);
        ready.in(1, 4, SpaceLabel.KITCHEN, false);
        ready.live(1, 2, 3, 4);
    }
}
