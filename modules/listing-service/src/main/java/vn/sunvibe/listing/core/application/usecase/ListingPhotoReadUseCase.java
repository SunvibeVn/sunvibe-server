package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException;
import vn.sunvibe.listing.core.application.exception.PhotoRateLimitedException;
import vn.sunvibe.listing.core.application.exception.PhotoServerBusyException;
import vn.sunvibe.listing.core.application.exception.PhotoVariantUnknownException;
import vn.sunvibe.listing.core.application.query.PhotoReadView;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;

/**
 * Use Case Interface - the staff read of a photo's image (ADR-011 decision 2, ADR-013 decision 2; listing-publish E06-S13
 * spec 4.2, 5.6): the private bytes, through this application only.
 */
public interface ListingPhotoReadUseCase {

    /**
     * Whether images are served at all, asked before anything of the request is looked at.
     *
     * @throws ListingPhotoRefusedException MEDIA_SERVING_DISABLED
     */
    void requireServing();

    /**
     * Opens one of the three images of a photo that a revision of the listing holds now, whatever that revision's status.
     * The caller sends it with no transaction open and closes it, which ends the read; until then it counts among the
     * reads of the viewer and of the instance. The refusals come in the order given here; one before the last three counts
     * nothing in the viewer's budget.
     *
     * @param variant {@code thumbnail}, {@code preview} or {@code full}
     * @throws ListingNotFoundException       a malformed or unknown id, a listing the viewer may not read, or a photo that no
     *                                        revision of it holds; the id's form is checked before the variant
     * @throws PhotoVariantUnknownException   another word than the three
     * @throws ListingPhotoRefusedException   MEDIA_NOT_AVAILABLE: the photo is not READY, or the store has lost the object
     * @throws PhotoRateLimitedException      {@code concurrency}: the viewer's six reads run; {@code budget}: their reads of
     *                                        this image in this hour are used up
     * @throws PhotoServerBusyException       the instance has all its reads running
     * @throws PhotoStoreUnavailableException the store does not answer
     */
    PhotoReadView open(String listingId, String photoId, String variant, ListingViewer viewer);
}
