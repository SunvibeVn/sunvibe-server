package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode;

/**
 * Public photo copies may still be readable, so their removal has to be tried again (listing-publish E06-S14 spec 5.7). Its
 * text is fixed but for the code: it names no copy, address or listing.
 */
public class PhotoRemovalFailedException extends RuntimeException {

    public PhotoRemovalFailedException(PhotoCopyErrorCode code) {
        super("the removal of public photo copies is not finished: " + code);
    }
}
