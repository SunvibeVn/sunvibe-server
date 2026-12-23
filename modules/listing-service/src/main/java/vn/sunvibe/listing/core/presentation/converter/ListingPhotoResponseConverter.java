package vn.sunvibe.listing.core.presentation.converter;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.query.ListingPhotoView;
import vn.sunvibe.listing.core.application.query.PhotographersView;
import vn.sunvibe.listing.core.application.query.RevisionPhotosView;
import vn.sunvibe.listing.core.presentation.dto.response.ListingPhotoConsentResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingPhotoItemResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingPhotographerItemResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingPhotographersResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingRevisionPhotosResponse;

/** The photo reads and results into their answers (listing-publish E06-S11 spec 4.1): a pure function of its arguments. */
@Component
public class ListingPhotoResponseConverter {

    public ListingPhotoItemResponse toItem(ListingPhotoView photo) {
        return new ListingPhotoItemResponse(photo.photoId(), photo.status().name(), photo.spaceLabel().name(),
                photo.captionOrNull(), photo.capturedOn(), photo.photographerId(), photo.photographerNameOrNull(),
                photo.addedAt(), photo.uploadDeadlineOrNull(), photo.sizeBytes(),
                photo.rejectionReasonOrNull() == null ? null : photo.rejectionReasonOrNull().name(),
                photo.processingDelayed(), photo.cover());
    }

    public ListingRevisionPhotosResponse toRevisionPhotos(RevisionPhotosView view) {
        return new ListingRevisionPhotosResponse(view.revisionNo(), view.photos().stream().map(this::toItem).toList(),
                new ListingPhotoConsentResponse(view.interior(), view.exterior(), view.advertisingAllowed()),
                view.limit(), view.mayUpload(), view.intakePaused(), view.servingEnabled());
    }

    public ListingPhotographersResponse toPhotographers(PhotographersView view) {
        return new ListingPhotographersResponse(view.items().stream()
                .map(item -> new ListingPhotographerItemResponse(item.userId(), item.displayName()))
                .toList());
    }
}
