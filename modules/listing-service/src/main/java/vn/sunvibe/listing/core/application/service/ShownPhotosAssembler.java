package vn.sunvibe.listing.core.application.service;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.query.ListingPublicPhotoView;
import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.domain.model.photo.PhotoDisplayScope;
import vn.sunvibe.listing.core.domain.model.photo.ShownPhoto;
import vn.sunvibe.listing.core.domain.policy.photo.PhotoDisplayPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository.PublicPhotoRow;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Composes the photos the public answer about a listing shows (listing-publish E06-S14 spec 5.6): those of its publication
 * whose space the permission covers at this read, in one statement of its caller's transaction. The caller asks only for a
 * listing it found shown, with the permission of the answer E05 gave for it. The space ends here: no view carries it.
 */
@Component
public class ShownPhotosAssembler {

    private final ListingPhotoCopyDomainRepository copies;
    private final PhotoPublicationSettings settings;

    public ShownPhotosAssembler(ListingPhotoCopyDomainRepository copies, PhotoPublicationSettings settings) {
        this.copies = copies;
        this.settings = settings;
    }

    /** None, and no read, while photo publication is off or the permission covers nothing. */
    public Shown shownPhotos(String listingId, PhotoDisplayScope scope) {
        if (!settings.publicationEnabled() || scope.coversNothing()) {
            return Shown.NONE;
        }
        List<PublicPhotoRow> rows = copies.findPublicPhotos(listingId);
        Map<String, PublicPhotoRow> byImageId = rows.stream()
                .collect(Collectors.toMap(PublicPhotoRow::imageId, Function.identity()));
        List<ShownPhoto> shown = PhotoDisplayPolicy.shown(rows.stream()
                .map(row -> new ShownPhoto(row.imageId(), row.label(), row.cover(), row.captionOrNull(),
                        row.capturedOn()))
                .toList(), scope);
        return new Shown(shown.stream().map(photo -> viewOf(photo, byImageId.get(photo.ref()))).toList(),
                PhotoDisplayPolicy.takenOnOrNull(shown));
    }

    private static ListingPublicPhotoView viewOf(ShownPhoto photo, PublicPhotoRow row) {
        return new ListingPublicPhotoView(photo.ref(), row.previewWidth(), row.previewHeight(), row.thumbnailWidth(),
                row.thumbnailHeight(), photo.cover(), photo.captionOrNull());
    }

    /** The photos in the order they are shown, and the earliest day one of them was taken; null without a photo. */
    public record Shown(List<ListingPublicPhotoView> photos, LocalDate takenOnOrNull) {

        public static final Shown NONE = new Shown(List.of(), null);

        public Shown {
            photos = List.copyOf(photos);
        }
    }
}
