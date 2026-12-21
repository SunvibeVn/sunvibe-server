package vn.sunvibe.listing.core.presentation.converter;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.command.PhotoCreateCommand;
import vn.sunvibe.listing.core.application.command.PhotoRemoveCommand;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.presentation.dto.request.ListingPhotoCreateRequest;

import java.time.LocalDate;

/** The photo requests to commands (listing-publish E06-S11 spec 4.2, 4.4): a pure function of its arguments. */
@Component
public class ListingPhotoRequestConverter {

    /**
     * The date and the label, which the request constraints checked, as values; the caption as typed, which the command
     * stores normalized.
     */
    public PhotoCreateCommand toCommand(String listingId, Integer revisionNoOrNull, ListingPhotoCreateRequest request) {
        return new PhotoCreateCommand(listingId, revisionNoOrNull, request.uploadKey(), request.photographerId(),
                LocalDate.parse(request.capturedOn()), SpaceLabel.valueOf(request.spaceLabel()), request.caption(),
                request.takenAtUnit(), request.unitUnoccupied(), request.takenWhilePermitted(), request.sizeBytes(),
                request.contentSha256());
    }

    public PhotoRemoveCommand toRemoveCommand(String listingId, Integer revisionNoOrNull, String photoId) {
        return new PhotoRemoveCommand(listingId, revisionNoOrNull, photoId);
    }
}
