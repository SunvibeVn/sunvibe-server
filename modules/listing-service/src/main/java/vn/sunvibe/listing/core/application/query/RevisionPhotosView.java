package vn.sunvibe.listing.core.application.query;

import java.util.List;

/**
 * A revision's photos and what the unit's photo permission allows now (listing-publish US-3 AC-1, AC-4; E06-S11 spec
 * 4.5, E06-S13 spec 4.3).
 *
 * @param photos             a Draft's live photos, any other revision's received ones: by their place, then those
 *                           without one in (added time, id) order
 * @param interior           whether listing photos of the unit may be uploaded now; false when E05 answers nothing
 * @param exterior           whether a photo of the outside may be uploaded too
 * @param advertisingAllowed whether the unit may be advertised now at all; false when E05 answers nothing
 * @param limit              the most photos a revision takes
 * @param mayUpload          whether the caller may add a photo now; the command decides again
 * @param intakePaused       whether uploads are on and listing takes no photo now, for anybody; never with mayUpload
 * @param servingEnabled     whether the images of the photos are served now, for anybody
 */
public record RevisionPhotosView(int revisionNo, List<ListingPhotoView> photos, boolean interior, boolean exterior,
                                 boolean advertisingAllowed, int limit, boolean mayUpload, boolean intakePaused,
                                 boolean servingEnabled) {

    public RevisionPhotosView {
        photos = List.copyOf(photos);
    }
}
