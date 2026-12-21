package vn.sunvibe.listing.core.application.query;

import java.util.List;

/**
 * A revision's photos and what the unit's photo permission allows now (listing-publish US-3 AC-1, AC-4; E06-S11 spec
 * 4.5).
 *
 * @param photos    a Draft's live photos, any other revision's received ones, in (added time, id) order
 * @param interior  whether listing photos of the unit may be uploaded now; false when E05 answers nothing
 * @param exterior  whether a photo of the outside may be uploaded too
 * @param limit     the most photos a revision takes
 * @param mayUpload whether the caller may add a photo now; the command decides again
 */
public record RevisionPhotosView(int revisionNo, List<ListingPhotoView> photos, boolean interior, boolean exterior,
                                 int limit, boolean mayUpload) {

    public RevisionPhotosView {
        photos = List.copyOf(photos);
    }
}
