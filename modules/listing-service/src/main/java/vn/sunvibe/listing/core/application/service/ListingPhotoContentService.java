package vn.sunvibe.listing.core.application.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import vn.sunvibe.listing.core.application.command.PhotoBodyInput;
import vn.sunvibe.listing.core.application.command.PhotoContentCommand;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException;
import vn.sunvibe.listing.core.application.exception.PhotoRequestMalformedException;
import vn.sunvibe.listing.core.application.exception.PhotoServerBusyException;
import vn.sunvibe.listing.core.application.query.PhotoContentResult;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings;
import vn.sunvibe.listing.core.application.shared.PhotoBodySlots;
import vn.sunvibe.listing.core.application.shared.PhotoContentHeaders;
import vn.sunvibe.listing.core.application.shared.PhotoContentHeaders.ContentHeaders;
import vn.sunvibe.listing.core.application.shared.PhotoHealthProbes;
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.application.shared.external.media.ListingPhotoStorePort;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoBodySpoolPort;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoBodySpoolPort.SpooledBody;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoCommandUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoCommandUseCase.ContentClaim;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoContentUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;
import vn.sunvibe.shared.time.AppClock;
import vn.sunvibe.shared.transaction.ChangeInProgressException;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Use Case Implementation - the content upload of a photo (listing-publish US-3 AC-2; E06-S11 spec 4.3, 5.5, 5.6): the
 * header checks, the instance's body slot, the claim, the body read into the private spool and compared with its
 * digest, one create-only write to the quarantine, the commit.
 *
 * <p>It is not transactional on purpose (ADR-011): the claim, the commit, the release and the settle are short
 * transactions of the command use case, and none is open while bytes come or go. Whatever fails after the claim gives the
 * photo back. The attempt's own object goes when the store did not answer its write, and after a commit without a result
 * once the database says that the photo does not hold it (E06-S12 spec 5.5). Each of these steps is logged when it fails,
 * and the caller gets the first failure; the slot is given back on every way out. A store that did not answer is told to
 * the health of the intake, which asks it again without this caller (E06-S13 spec 5.5).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ListingPhotoContentService implements ListingPhotoContentUseCase {

    private final ListingPhotoCommandUseCase commands;
    private final PhotoBodySlots slots;
    private final PhotoBodySpoolPort spool;
    private final ListingPhotoStorePort store;
    private final ListingPhotoSettings settings;
    private final PhotoHealthProbes probes;

    @Override
    public PhotoContentResult upload(PhotoContentCommand command, PhotoBodyInput body, ListingViewer viewer) {
        ContentHeaders declared = PhotoContentHeaders.check(body.contentTypeOrNull(), body.contentLength(),
                body.contentDigestOrNull());
        if (!settings.uploadEnabled()) {
            throw new ListingPhotoRefusedException(ListingPhotoRefusedException.Reason.MEDIA_UPLOAD_DISABLED);
        }
        if (!slots.tryAcquire()) {
            throw new PhotoServerBusyException();
        }
        try {
            ContentClaim claim = commands.claimContent(command, declared, viewer);
            return receiveAndCommit(command, body, declared, claim, viewer);
        } finally {
            slots.release();
        }
    }

    private PhotoContentResult receiveAndCommit(PhotoContentCommand command, PhotoBodyInput body,
                                                ContentHeaders declared, ContentClaim claim, ListingViewer viewer) {
        String key = receiveOrGiveBack(body, declared, claim);
        try {
            Instant receivedAt = AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
            return commands.commitContent(command, claim.token(), key, receivedAt, viewer);
        } catch (RuntimeException | Error e) {
            settle(command.listingId(), claim, key);
            throw e;
        }
    }

    private String receiveOrGiveBack(PhotoBodyInput body, ContentHeaders declared, ContentClaim claim) {
        try {
            return receive(body, declared, claim);
        } catch (PhotoStoreUnavailableException e) {
            release(claim);
            probes.failed(PhotoPauseReason.STORE, AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS));
            // the store may hold the bytes although its answer was lost
            delete(claim, PhotoObjectKeys.source(claim.photoId(), claim.token()));
            throw e;
        } catch (RuntimeException | Error e) {
            // no object of this attempt: it wrote nothing, or the key it met is not its own
            release(claim);
            throw e;
        }
    }

    /** Reads the whole body, compares its digest and writes the attempt's object; the spooled file is gone after it. */
    private String receive(PhotoBodyInput body, ContentHeaders declared, ContentClaim claim) {
        try (SpooledBody spooled = spool.receive(body.stream(), declared.length(), claim.bodyDeadline())) {
            if (!spooled.sha256Hex().equals(declared.sha256Hex())) {
                throw new PhotoRequestMalformedException("Content-Digest", false);
            }
            InputStream content = spooled.open();
            try {
                return store.put(claim.photoId(), claim.token(), content, spooled.length());
            } finally {
                closeQuietly(content, claim);
            }
        }
    }

    /** A read file that does not close leaves the object as it was written, so the upload goes on. */
    private static void closeQuietly(InputStream content, ContentClaim claim) {
        try {
            content.close();
        } catch (IOException e) {
            log.warn("The spooled body of listing photo {} could not be closed", claim.photoId());
        }
    }

    /**
     * The end of an upload whose commit gave no result. A refusal rolled back; anything else may have been committed, so
     * the database is asked in every case and no exception is sorted into one of the two (E06-S12 spec 5.5). When it
     * does not answer either, or not in time, the object stays: it may be the photo's only source, and the sweep
     * decides.
     */
    private void settle(String listingId, ContentClaim claim, String key) {
        boolean kept;
        try {
            kept = commands.settleContentClaim(listingId, claim.photoId(), claim.token(), key);
        } catch (ChangeInProgressException e) {
            // the listing is still held: the claim ends without its row, so that the same request may be sent again
            log.warn("The upload of listing photo {} could not be settled, its listing is held", claim.photoId());
            release(claim);
            return;
        } catch (RuntimeException e) {
            log.warn("The upload of listing photo {} could not be settled ({})", claim.photoId(),
                    e.getClass().getSimpleName());
            return;
        }
        if (!kept) {
            delete(claim, key);
        }
    }

    /** A claim left behind ends by itself. */
    private void release(ContentClaim claim) {
        try {
            commands.releaseContentClaim(claim.photoId(), claim.token());
        } catch (RuntimeException e) {
            log.warn("The upload claim of listing photo {} could not be released ({})", claim.photoId(),
                    e.getClass().getSimpleName());
        }
    }

    /** An object left behind is private and named by nothing until the sweep takes it. */
    private void delete(ContentClaim claim, String key) {
        try {
            store.delete(key);
        } catch (RuntimeException e) {
            log.warn("The object of an upload of listing photo {} could not be deleted ({})", claim.photoId(),
                    e.getClass().getSimpleName());
        }
    }
}
