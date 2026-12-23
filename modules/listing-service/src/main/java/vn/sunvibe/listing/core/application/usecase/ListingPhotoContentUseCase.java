package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.application.command.PhotoBodyInput;
import vn.sunvibe.listing.core.application.command.PhotoContentCommand;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException;
import vn.sunvibe.listing.core.application.exception.PhotoContentTooLargeException;
import vn.sunvibe.listing.core.application.exception.PhotoRequestMalformedException;
import vn.sunvibe.listing.core.application.exception.PhotoServerBusyException;
import vn.sunvibe.listing.core.application.query.PhotoContentResult;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;

/**
 * Use Case - the content upload of a recorded photo (listing-publish US-3 AC-2; E06-S11 spec 4.3). No transaction may
 * be open around it.
 */
public interface ListingPhotoContentUseCase {

    /**
     * Receives the photo's bytes, once. The refusals decided before a byte is read leave the body untouched, so the
     * caller may close the connection; a photo whose upload failed later waits for its bytes again until its deadline.
     * The refusals of {@link ListingPhotoCommandUseCase#claimContent} and
     * {@link ListingPhotoCommandUseCase#commitContent} pass through.
     *
     * @throws PhotoRequestMalformedException a header is missing, malformed or not the recorded one; the body is not as
     *                                        long as declared, stopped or came too slowly; its digest is another
     * @throws PhotoContentTooLargeException  the declared length is above 20 MiB
     * @throws ListingPhotoRefusedException   uploads are off
     * @throws PhotoServerBusyException       this instance receives as many bodies as it takes
     * @throws PhotoStoreUnavailableException the store did not take the bytes
     */
    PhotoContentResult upload(PhotoContentCommand command, PhotoBodyInput body, ListingViewer viewer);
}
