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
import vn.sunvibe.listing.core.application.shared.external.media.ListingPhotoStorePort;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoBodySpoolPort;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoBodySpoolPort.SpooledBody;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoCommandUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoCommandUseCase.ContentClaim;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoContentUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.shared.time.AppClock;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Use Case Implementation - the content upload of a photo (listing-publish US-3 AC-2; E06-S11 spec 4.3, 5.5, 5.6): the
 * header checks, the instance's body slot, the claim, the body read into the private spool and compared with its
 * digest, one create-only write to the quarantine, the commit.
 *
 * <p>It is not transactional on purpose (ADR-011): the claim, the commit and the release are short transactions of the
 * command use case, and none is open while bytes come or go. Whatever fails after the claim gives the photo back, and
 * whatever fails after the write deletes the attempt's own object first; the slot is given back on every way out.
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
        String keyOrNull = null;
        boolean committed = false;
        try {
            keyOrNull = receive(body, declared, claim);
            Instant receivedAt = AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
            PhotoContentResult result = commands.commitContent(command, claim.token(), keyOrNull, receivedAt, viewer);
            committed = true;
            return result;
        } finally {
            if (!committed) {
                giveBack(claim, keyOrNull);
            }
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
     * The end of an upload that was not committed. Neither step hides the reason it failed: an object left behind is
     * private and named by nothing, and a claim left behind ends by itself.
     */
    private void giveBack(ContentClaim claim, String keyOrNull) {
        if (keyOrNull != null) {
            try {
                store.delete(keyOrNull);
            } catch (RuntimeException e) {
                log.warn("The object of an upload of listing photo {} could not be deleted ({})", claim.photoId(),
                        e.getClass().getSimpleName());
            }
        }
        try {
            commands.releaseContentClaim(claim.photoId(), claim.token());
        } catch (RuntimeException e) {
            log.warn("The upload claim of listing photo {} could not be released ({})", claim.photoId(),
                    e.getClass().getSimpleName());
        }
    }
}
