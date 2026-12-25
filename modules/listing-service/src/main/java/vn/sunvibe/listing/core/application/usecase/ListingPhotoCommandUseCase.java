package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.application.command.PhotoArrangeCommand;
import vn.sunvibe.listing.core.application.command.PhotoContentCommand;
import vn.sunvibe.listing.core.application.command.PhotoCreateCommand;
import vn.sunvibe.listing.core.application.command.PhotoRemoveCommand;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException;
import vn.sunvibe.listing.core.application.exception.ListingRefusedException;
import vn.sunvibe.listing.core.application.exception.PhotoRateLimitedException;
import vn.sunvibe.listing.core.application.exception.PhotoRequestMalformedException;
import vn.sunvibe.listing.core.application.query.PhotoContentResult;
import vn.sunvibe.listing.core.application.query.PhotoCreateResult;
import vn.sunvibe.listing.core.application.shared.PhotoContentHeaders.ContentHeaders;
import vn.sunvibe.listing.core.domain.exception.ListingChangedException;
import vn.sunvibe.listing.core.domain.exception.PhotoDetailsException;
import vn.sunvibe.listing.core.domain.exception.PhotoUploadKeyTakenException;
import vn.sunvibe.listing.core.domain.exception.RevisionStateException;
import vn.sunvibe.shared.transaction.ChangeInProgressException;

import java.time.Instant;

/**
 * Use Case - the commands on a Draft's photos (listing-publish US-3, BR-5; E06-S11 spec 4.2 to 4.4, 5.5). Each runs in
 * its own short transaction, and each but {@link #releaseContentClaim} and {@link #settleContentClaim} is the assigned
 * Sale's and answers first, in this order: {@link ListingNotFoundException} for an unknown, malformed or out-of-scope
 * listing, revision or photo; {@link ListingRefusedException} {@code LISTING_ARCHIVED}; {@link ListingChangedException}
 * when the listing's row is gone behind its lock; {@link RevisionStateException} {@code REVISION_NOT_DRAFT}. The
 * command's own refusals follow.
 */
public interface ListingPhotoCommandUseCase {

    /**
     * Records a photo of a Draft whose bytes are sent next, or answers the photo the same request recorded before.
     *
     * @throws ListingPhotoRefusedException uploads are off (before anything is read), the upload key was used for
     *                                      another photo, the permission is off, or the revision is full
     * @throws PhotoDetailsException        the details the photo breaks, all of them
     * @throws PhotoRateLimitedException    {@code records}
     * @throws PhotoUploadKeyTakenException a create on another listing took the upload key at the same time
     */
    PhotoCreateResult create(PhotoCreateCommand command, ListingViewer viewer);

    /**
     * Takes a photo out of a Draft; the photo and its bytes stay (listing-publish BR-5). It needs no photo permission.
     *
     * @throws ListingPhotoRefusedException {@code MEDIA_UPLOAD_IN_PROGRESS}
     */
    void remove(PhotoRemoveCommand command, ListingViewer viewer);

    /**
     * Sets the order and the cover of a Draft's photos, all of them at once (listing-publish US-3 AC-4, BR-5; E06-S13 spec
     * 4.1). An arrangement the revision already has writes nothing.
     *
     * @throws ListingPhotoRefusedException {@code PHOTO_LIST_CHANGED}: the list is not exactly the Draft's live photos
     */
    void arrange(PhotoArrangeCommand command, ListingViewer viewer);

    /**
     * Holds the uploader's photo for one content upload of the declared length and digest.
     *
     * @throws ListingPhotoRefusedException   the photo has its bytes, waited too long, is being uploaded, or the
     *                                        permission is off
     * @throws PhotoRequestMalformedException the declared length or digest is not the recorded one
     * @throws PhotoRateLimitedException      {@code bodies}
     */
    ContentClaim claimContent(PhotoContentCommand command, ContentHeaders declared, ListingViewer viewer);

    /**
     * Marks the photo received with its stored object, if the claim is still this upload's and everything the claim
     * checked still holds; the capture date is checked again at the receipt date.
     *
     * @throws ListingPhotoRefusedException another upload took the photo, or the permission is off
     * @throws PhotoDetailsException        the capture date left its window
     */
    PhotoContentResult commitContent(PhotoContentCommand command, String token, String quarantineKey,
                                     Instant receivedAt, ListingViewer viewer);

    /** Gives a photo back after an upload that did not finish; a claim of another token stays. */
    void releaseContentClaim(String photoId, String token);

    /**
     * After a commit that did not answer: whether the photo holds this object, so that the object must stay. When it does
     * not, or the listing or the photo is gone, the object may go; a claim this upload still has is given back. It asks
     * what the row holds and not who may, so it is nobody's command (E06-S12 spec 5.5).
     *
     * @throws ChangeInProgressException when a lock was not free in time: nothing is known then, and the object stays
     */
    boolean settleContentClaim(String listingId, String photoId, String token, String quarantineKey);

    /** One content upload's hold of a photo: its token, and until when the whole body must have come. */
    record ContentClaim(String photoId, String token, Instant bodyDeadline) {
    }
}
