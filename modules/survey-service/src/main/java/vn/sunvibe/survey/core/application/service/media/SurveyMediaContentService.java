package vn.sunvibe.survey.core.application.service.media;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import vn.sunvibe.survey.core.application.command.media.ContentBody;
import vn.sunvibe.survey.core.application.command.media.UploadContentCommand;
import vn.sunvibe.survey.core.application.exception.media.MediaBodyIncompleteException;
import vn.sunvibe.survey.core.application.exception.media.MediaRequestMalformedException;
import vn.sunvibe.survey.core.application.exception.media.MediaSpoolUnavailableException;
import vn.sunvibe.survey.core.application.exception.media.MediaStoreUnavailableException;
import vn.sunvibe.survey.core.application.query.media.MediaContentResult;
import vn.sunvibe.survey.core.application.service.media.SurveyMediaCommandService.ContentClaim;
import vn.sunvibe.survey.core.application.service.media.SurveyMediaCommandService.ContentTarget;
import vn.sunvibe.survey.core.application.shared.media.MediaBodySlots;
import vn.sunvibe.survey.core.application.shared.media.MediaClock;
import vn.sunvibe.survey.core.application.shared.media.MediaContentHeaders;
import vn.sunvibe.survey.core.application.shared.media.MediaStartLimiter;
import vn.sunvibe.survey.core.application.shared.media.MediaContentHeaders.ContentHeaders;
import vn.sunvibe.survey.core.application.shared.external.lead.SurveyViewer;
import vn.sunvibe.survey.core.application.shared.external.media.MediaBodySpool;
import vn.sunvibe.survey.core.application.shared.external.media.MediaBodySpool.SpooledBody;
import vn.sunvibe.media.store.MediaObjectStore;
import vn.sunvibe.survey.core.application.shared.external.media.MediaProbeRequests;
import vn.sunvibe.media.store.StoreUnavailableException;
import vn.sunvibe.survey.core.application.usecase.media.SurveyMediaContentUseCase;

/**
 * The content upload of a survey photo (survey-media spec 4.4 step 2, the content order of 5.4, A-3, A-13): the header
 * checks, the authority checks, the body slots, the claim, the body read into the private spool and checked against
 * its digest, one create-only write to the store and the commit, each transaction short and none open while bytes
 * move. Answers decided before the slots read nothing (the controller closes the connection); every later refusal
 * drains the declared body first, inside the slots, so the client reads the answer.
 */
@Service
public class SurveyMediaContentService implements SurveyMediaContentUseCase {

    /** survey-media spec A-13: a body is read within 10 minutes of its claim. */
    public static final Duration BODY_DEADLINE = Duration.ofMinutes(10);

    private static final Logger log = LoggerFactory.getLogger(SurveyMediaContentService.class);
    private static final int DRAIN_BUFFER = 64 * 1024;

    private final SurveyMediaCommandService commands;
    private final MediaStartLimiter starts;
    private final MediaBodySlots bodySlots;
    private final MediaObjectStore store;
    private final MediaBodySpool spool;
    private final MediaProbeRequests probes;
    private final MediaClock clock;

    public SurveyMediaContentService(SurveyMediaCommandService commands, MediaStartLimiter starts,
                                     MediaBodySlots bodySlots, MediaObjectStore store, MediaBodySpool spool,
                                     MediaProbeRequests probes,
                                     MediaClock clock) {
        this.commands = commands;
        this.starts = starts;
        this.bodySlots = bodySlots;
        this.store = store;
        this.spool = spool;
        this.probes = probes;
        this.clock = clock;
    }

    @Override
    public MediaContentResult upload(SurveyViewer viewer, boolean viewerCanHold, UploadContentCommand command,
                                     ContentBody body) {
        ContentHeaders headers = MediaContentHeaders.check(command);
        // Both may wait for a lock; after them the body slots limit what one user does (SV-473)
        Start start = starts.run(viewer.userId(), () -> new Start(
                commands.authorizeContent(viewer, command.mediaId()), bodySlots.acquire(viewer.userId())));
        ContentTarget target = start.target();
        try (MediaBodySlots.Lease slots = start.slots()) {
            ContentClaim claim;
            try {
                claim = commands.claimContent(viewer, viewerCanHold, target, headers);
            } catch (RuntimeException refused) {
                drain(body, headers.length());
                throw refused;
            }
            if (claim.isReplay()) {
                drain(body, headers.length());
                return claim.replayOrNull();
            }
            return receiveAndCommit(viewer, viewerCanHold, target, headers, claim, body);
        }
    }

    /** An upload whose caller was checked, with its body slots. */
    private record Start(ContentTarget target, MediaBodySlots.Lease slots) {
    }

    private MediaContentResult receiveAndCommit(SurveyViewer viewer, boolean viewerCanHold, ContentTarget target,
                                                ContentHeaders headers, ContentClaim claim, ContentBody body) {
        Instant deadline = claim.claimedAt().plus(BODY_DEADLINE);
        SpooledBody spooled;
        try {
            spooled = spool.receive(body.open(), headers.length(), deadline);
        } catch (MediaBodyIncompleteException e) {
            commands.releaseContentClaim(target, claim.token());
            throw e;
        } catch (MediaSpoolUnavailableException e) {
            commands.releaseContentClaim(target, claim.token());
            // the client still sends: the rest is read within the body's own deadline, so the body slot does not outlive it
            drain(body, headers.length(), deadline);
            throw notSpooled(target);
        }
        try (spooled) {
            if (!spooled.sha256Hex().equals(headers.sha256Hex())) {
                commands.releaseContentClaim(target, claim.token());
                throw new MediaRequestMalformedException("Content-Digest", false);
            }
            write(target, claim, spooled);
        }
        AtomicBoolean deleted = new AtomicBoolean();
        try {
            return commands.commitContent(viewer, viewerCanHold, target, claim, headers.length(), () -> {
                deleted.set(true);
                deleteQuietly(target, claim.receiveKey());
            });
        } catch (RuntimeException failed) {
            // Changes nothing on a photo that is stored: it no longer has this token. Only when neither the commit nor this
            // says that the file is nobody's does it stay, for the orphan sweep (SV-488, survey-media spec A-17)
            if (commands.releaseContentClaim(target, claim.token()) && !deleted.get()) {
                deleteQuietly(target, claim.receiveKey());
            }
            throw failed;
        }
    }

    /** This server's spool failed, not the client and not the store: 503, the same request may be sent again, no store probe. */
    private static MediaStoreUnavailableException notSpooled(ContentTarget target) {
        log.warn("Survey photo {} was not received: the spool is unavailable", target.mediaId());
        return new MediaStoreUnavailableException();
    }

    /**
     * One create-only write of known length (survey-media spec I-3); a store failure answers 503 and asks for a store
     * probe (A-18). A spooled copy that fails while the store reads it ends the write the same way, but the store is
     * not to blame: no probe.
     */
    private void write(ContentTarget target, ContentClaim claim, SpooledBody spooled) {
        try (InputStream content = spooled.open()) {
            MediaObjectStore.PutOutcome outcome = store.putCreateOnly(MediaObjectStore.Bucket.QUARANTINE,
                    claim.receiveKey(), content, spooled.length());
            if (outcome != MediaObjectStore.PutOutcome.CREATED) {
                // a fresh attempt key never exists: the store answered wrongly
                throw new StoreUnavailableException(StoreUnavailableException.WRONG_ANSWER);
            }
        } catch (MediaSpoolUnavailableException e) {
            // the spooled copy could not be opened, so nothing was sent to the store
            commands.releaseContentClaim(target, claim.token());
            throw notSpooled(target);
        } catch (StoreUnavailableException | IOException e) {
            boolean spoolFailed = spooled.readFailed();
            String code = spoolFailed ? "SPOOL_IO"
                    : e instanceof StoreUnavailableException unavailable ? unavailable.code() : "STORE_IO";
            log.warn("Survey photo {} could not be stored ({})", target.mediaId(), code);
            deleteQuietly(target, claim.receiveKey());
            commands.releaseContentClaim(target, claim.token());
            if (!spoolFailed) {
                probes.requestStoreProbe();
            }
            throw new MediaStoreUnavailableException();
        }
    }

    private void deleteQuietly(ContentTarget target, String key) {
        try {
            store.delete(MediaObjectStore.Bucket.QUARANTINE, key);
        } catch (RuntimeException e) {
            if (e instanceof StoreUnavailableException) {
                probes.requestStoreProbe();
            }
            // the orphan sweep deletes it later (survey-media spec A-17); ids only
            log.warn("Could not delete the upload attempt of survey photo {}", target.mediaId());
        }
    }

    /**
     * survey-media spec A-13: reads and discards the rest of the declared body (at most 20 MiB, never stored) so the client reads
     * the answer; a client that stops sending ends the drain at the container's read timeout or the deadline.
     */
    private void drain(ContentBody body, long declaredLength) {
        drain(body, declaredLength, clock.now().plus(BODY_DEADLINE));
    }

    private void drain(ContentBody body, long declaredLength, Instant deadline) {
        byte[] buffer = new byte[DRAIN_BUFFER];
        long left = declaredLength;
        try {
            InputStream in = body.open();
            while (left > 0 && clock.now().isBefore(deadline)) {
                int read = in.read(buffer, 0, (int) Math.min(buffer.length, left));
                if (read < 0) {
                    return;
                }
                left -= read;
            }
        } catch (IOException | RuntimeException e) {
            // the client stopped sending: the answer goes out anyway
        }
    }
}
