package vn.sunvibe.listing.core.application.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.application.shared.PublicPhotoSweepTimes;
import vn.sunvibe.listing.core.application.shared.external.imagehost.ImageHostPort;
import vn.sunvibe.listing.core.application.shared.external.imagehost.ImageHostUnavailableException;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoVariantReadPort;
import vn.sunvibe.listing.core.application.shared.external.media.PublicPhotoDeletePort;
import vn.sunvibe.listing.core.application.shared.external.media.PublicPhotoPutPort;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoCopyUseCase;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode;
import vn.sunvibe.listing.core.domain.policy.photo.PhotoCopyPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository.Source;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.time.AppClock;
import vn.sunvibe.shared.transaction.ChangeInProgressException;
import vn.sunvibe.shared.transaction.CommandTransaction;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Use Case Implementation - the worker of the public photo copies (listing-publish E06-S14 spec 5.4; ADR-013 decision 4 and
 * its amendment, points 2 and 3). It claims one due attempt, reads both private files whole and compares them with their
 * rows, writes them under the attempt's random name and puts the copy live. A failed attempt is followed by another one
 * under a new name, or the photo is recorded as failed. The due work takes up what has no worker any more.
 *
 * <p>It is not transactional on purpose: the claim, the step to live, the failure and the record of a pass are short
 * transactions of their own, and none is open while a store or the image host is asked. The lease's token fences every
 * step, so a run that lost its attempt changes nothing. Logs hold a photo's id and fixed codes, never a key, the name of a
 * copy, a hash or the text of an exception.
 */
@Service
public class ListingPhotoCopyService implements ListingPhotoCopyUseCase {

    private static final Logger log = LoggerFactory.getLogger(ListingPhotoCopyService.class);

    /** What the public may load; the full size stays private. */
    private static final List<VariantKind> PUBLIC_KINDS = List.of(VariantKind.PREVIEW, VariantKind.THUMBNAIL);
    /** Of the lapsed attempts and of the passes, each. */
    private static final int COPIES_PER_TURN = 50;
    private static final Duration FAILED_PHOTOS_EVERY = Duration.ofMinutes(1);
    private static final int NOT_FOUND = 404;

    private final ListingPhotoCopyDomainRepository copies;
    private final PhotoCopySteps steps;
    private final PhotoPublicationSettings settings;
    private final PhotoVariantReadPort privateFiles;
    private final PublicPhotoPutPort publicFiles;
    private final PublicPhotoDeletePort publicRemovals;
    private final ImageHostPort imageHost;
    private final PublicPhotoSweepTimes sweeps;
    private final IdGenerator<String> tokens;
    /** READ COMMITTED: the claim passes over an attempt another instance has just taken. */
    private final TransactionTemplate transactions;
    private final CommandTransaction commands;
    private final InstantSource clock;
    private final FailedPhotos failedPhotos = new FailedPhotos();
    /** When the lines below were last written, null for never; only the one loop of the due work uses them. */
    private Instant failedPhotosReportedAtOrNull;
    private Instant overdueReportedAtOrNull;

    @Autowired
    public ListingPhotoCopyService(ListingPhotoCopyDomainRepository copies, PhotoCopySteps steps,
                                   PhotoPublicationSettings settings, PhotoVariantReadPort privateFiles,
                                   PublicPhotoPutPort publicFiles, PublicPhotoDeletePort publicRemovals,
                                   ImageHostPort imageHost, PublicPhotoSweepTimes sweeps, IdGenerator<String> tokens,
                                   TransactionTemplate transactions, CommandTransaction commands) {
        this(copies, steps, settings, privateFiles, publicFiles, publicRemovals, imageHost, sweeps, tokens, transactions,
                commands, AppClock::currentUTC);
    }

    /** The clock is a seam of the tests; production uses {@link AppClock}. */
    public ListingPhotoCopyService(ListingPhotoCopyDomainRepository copies, PhotoCopySteps steps,
                                   PhotoPublicationSettings settings, PhotoVariantReadPort privateFiles,
                                   PublicPhotoPutPort publicFiles, PublicPhotoDeletePort publicRemovals,
                                   ImageHostPort imageHost, PublicPhotoSweepTimes sweeps, IdGenerator<String> tokens,
                                   TransactionTemplate transactions, CommandTransaction commands, InstantSource clock) {
        this.copies = copies;
        this.steps = steps;
        this.settings = settings;
        this.privateFiles = privateFiles;
        this.publicFiles = publicFiles;
        this.publicRemovals = publicRemovals;
        this.imageHost = imageHost;
        this.sweeps = sweeps;
        this.tokens = tokens;
        this.transactions = new TransactionTemplate(transactions.getTransactionManager());
        this.transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.commands = commands;
        this.clock = clock;
    }

    @Override
    public boolean copyNext() {
        if (!settings.publicationEnabled()) {
            return false;
        }
        Instant claimedAt = now();
        String token = tokens.generateId();
        PhotoCopy attempt = transactions.execute(status -> copies.claimDue(token, claimedAt,
                PhotoCopyPolicy.leaseEnd(claimedAt)).orElse(null));
        if (attempt == null) {
            return false;
        }
        failureOf(attempt).ifPresent(code -> fail(attempt, code));
        return true;
    }

    /** The alerts come first: they ask nobody, so none of the calls after them holds them up. */
    @Override
    public void runDueWork() {
        reportFailedPhotos();
        reportOverdueSweep();
        each(copies.findLapsed(now(), COPIES_PER_TURN), attempt -> fail(attempt, PhotoCopyErrorCode.LEASE_ENDED));
        each(copies.findDuePasses(now(), COPIES_PER_TURN), this::makePass);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /**
     * Makes the copy, and says what went wrong; empty when it went live, was abandoned or was moved by somebody else. This
     * is the boundary of one attempt, so any error is caught and counts as one that may be over at the next try.
     */
    private Optional<PhotoCopyErrorCode> failureOf(PhotoCopy attempt) {
        try {
            Map<VariantKind, byte[]> files = new EnumMap<>(VariantKind.class);
            Optional<PhotoCopyErrorCode> failure = read(attempt.photoId(), files).or(() -> write(attempt, files));
            if (failure.isEmpty()) {
                commands.run("listing photo step to live", Isolation.READ_COMMITTED,
                        () -> steps.goLive(attempt, clock));
            }
            return failure;
        } catch (ChangeInProgressException e) {
            return Optional.of(PhotoCopyErrorCode.LISTING_BUSY);
        } catch (RuntimeException e) {
            log.warn("An attempt to copy listing photo {} broke off ({})", attempt.photoId(),
                    e.getClass().getSimpleName());
            return Optional.of(PhotoCopyErrorCode.UNEXPECTED);
        }
    }

    /** Fills in both files once each is the one its row describes; a row that is too large is not even read. */
    private Optional<PhotoCopyErrorCode> read(String photoId, Map<VariantKind, byte[]> files) {
        Map<VariantKind, Source> rows = copies.findSources(photoId).stream()
                .collect(Collectors.toMap(Source::kind, Function.identity()));
        for (VariantKind kind : PUBLIC_KINDS) {
            Source row = rows.get(kind);
            if (row == null) {
                return Optional.of(PhotoCopyErrorCode.SOURCE_MISSING);
            }
            if (row.sizeBytes() > kind.maxBytes()) {
                return Optional.of(PhotoCopyErrorCode.SOURCE_DIFFERS);
            }
            Optional<byte[]> file;
            try {
                file = privateFiles.read(photoId, row.attempt(), kind, row.sizeBytes());
            } catch (PhotoStoreUnavailableException e) {
                return Optional.of(PhotoCopyErrorCode.SOURCE_UNAVAILABLE);
            }
            if (file.isEmpty()) {
                return Optional.of(PhotoCopyErrorCode.SOURCE_MISSING);
            }
            if (file.get().length != row.sizeBytes() || !sha256(file.get()).equals(row.sha256())) {
                return Optional.of(PhotoCopyErrorCode.SOURCE_DIFFERS);
            }
            files.put(kind, file.get());
        }
        return Optional.empty();
    }

    /** Create-only, and each write only while the lease outlasts it (ADR-013 amendment, point 2). */
    private Optional<PhotoCopyErrorCode> write(PhotoCopy attempt, Map<VariantKind, byte[]> files) {
        for (VariantKind kind : PUBLIC_KINDS) {
            if (!PhotoCopyPolicy.mayWrite(attempt.leaseUntilOrNull(), now())) {
                return Optional.of(PhotoCopyErrorCode.LEASE_ENDED);
            }
            try {
                if (publicFiles.put(attempt.imageId(), kind, files.get(kind), PhotoCopyPolicy.CALL)
                        == PublicPhotoPutPort.Outcome.KEY_TAKEN) {
                    return Optional.of(PhotoCopyErrorCode.PUBLIC_KEY_TAKEN);
                }
            } catch (PhotoStoreUnavailableException e) {
                return Optional.of(PhotoCopyErrorCode.PUBLIC_STORE_UNAVAILABLE);
            }
        }
        return Optional.empty();
    }

    /** What cannot be recorded now is not lost: the attempt's lease ends, and the due work comes back to it. */
    private void fail(PhotoCopy attempt, PhotoCopyErrorCode code) {
        log.warn("LISTING_PHOTO_COPY_ATTEMPT_FAILED photoId={} code={} attempt={}", attempt.photoId(), code,
                attempt.attemptNo());
        try {
            if (commands.run("listing photo copy failure", Isolation.READ_COMMITTED,
                    () -> steps.fail(attempt, code, now()))) {
                failedPhotos.add(code, attempt.photoId());
            }
        } catch (RuntimeException e) {
            log.warn("The failed attempt of listing photo {} is left to its lease ({})", attempt.photoId(),
                    e.getClass().getSimpleName());
        }
    }

    /** One copy that breaks off keeps no other one waiting. An interrupt is the shutdown: the rest is for the next turn. */
    private static void each(List<PhotoCopy> due, Consumer<PhotoCopy> work) {
        for (PhotoCopy copy : due) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            try {
                work.accept(copy);
            } catch (RuntimeException e) {
                log.error("The due work on a copy of listing photo {} broke off ({})", copy.photoId(),
                        e.getClass().getSimpleName());
            }
        }
    }

    /**
     * A pass over an attempt that never went live. A write whose answer was lost may still land, so there is a second one
     * when none can land any more; only it asks the addresses, and only 404 from both closes the record.
     */
    private void makePass(PhotoCopy copy) {
        boolean second = copy.firstPassAtOrNull() != null;
        Optional<PhotoCopyErrorCode> failure = removalFailureOf(PhotoCopy.keysOf(copy.imageId()), second);
        Instant now = now();
        if (failure.isPresent()) {
            transactions.executeWithoutResult(status -> copies.postponePass(copy.imageId(),
                    now.plus(PhotoCopyPolicy.PASS_RETRY), failure.get()));
            log.atLevel(copy.removalFailures() == 0 ? Level.ERROR : Level.WARN).log(
                    "LISTING_PHOTO_COPY_REMOVAL_FAILED photoId={} code={}", copy.photoId(), failure.get());
        } else if (second) {
            transactions.executeWithoutResult(status -> copies.closeAbandoned(copy.imageId(), now));
        } else {
            transactions.executeWithoutResult(status -> copies.recordFirstPass(copy.imageId(), now,
                    PhotoCopyPolicy.secondPassAt(copy, copy.removingAtOrNull())));
        }
    }

    /** The code of the call that failed; those after it are not made. */
    private Optional<PhotoCopyErrorCode> removalFailureOf(List<String> keys, boolean askAddresses) {
        PhotoCopyErrorCode atThisCall = PhotoCopyErrorCode.PUBLIC_STORE_UNAVAILABLE;
        try {
            publicRemovals.delete(keys, PhotoCopyPolicy.CALL);
            atThisCall = PhotoCopyErrorCode.PURGE_FAILED;
            imageHost.purge(keys, PhotoCopyPolicy.CALL);
            atThisCall = PhotoCopyErrorCode.STILL_PUBLIC;
            boolean gone = !askAddresses || imageHost.statuses(keys, PhotoCopyPolicy.CALL).values().stream()
                    .allMatch(status -> status == NOT_FOUND);
            return gone ? Optional.empty() : Optional.of(atThisCall);
        } catch (PhotoStoreUnavailableException | ImageHostUnavailableException e) {
            return Optional.of(atThisCall);
        } catch (RuntimeException e) {
            return Optional.of(PhotoCopyErrorCode.UNEXPECTED);
        }
    }

    /** At most once a minute one line for each cause, about the photos recorded as failed since the last lines. */
    private void reportFailedPhotos() {
        Instant now = now();
        if (failedPhotosReportedAtOrNull != null
                && now.isBefore(failedPhotosReportedAtOrNull.plus(FAILED_PHOTOS_EVERY))) {
            return;
        }
        Map<PhotoCopyErrorCode, List<String>> failed = failedPhotos.take();
        failed.forEach((code, photoIds) -> log.error("LISTING_PHOTO_COPIES_FAILED code={} photos={} firstPhotoId={}",
                code, photoIds.size(), photoIds.getFirst()));
        if (!failed.isEmpty()) {
            failedPhotosReportedAtOrNull = now;
        }
    }

    /** A sweep that hangs cannot say so itself. */
    private void reportOverdueSweep() {
        Instant now = now();
        if (now.isBefore(sweeps.countedFrom().plus(PhotoCopyPolicy.SWEEP_OVERDUE_AFTER))) {
            overdueReportedAtOrNull = null;
        } else if (overdueReportedAtOrNull == null
                || !now.isBefore(overdueReportedAtOrNull.plus(PhotoCopyPolicy.SWEEP_OVERDUE_REPEAT))) {
            log.error("LISTING_PUBLIC_PHOTO_SWEEP_OVERDUE");
            overdueReportedAtOrNull = now;
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java platform provides SHA-256", e);
        }
    }

    /** By cause; the copies of this instance add to it, and the due work takes it for its line. A restart loses the line only. */
    private static final class FailedPhotos {

        private final Map<PhotoCopyErrorCode, List<String>> photoIds = new EnumMap<>(PhotoCopyErrorCode.class);

        private synchronized void add(PhotoCopyErrorCode code, String photoId) {
            photoIds.computeIfAbsent(code, key -> new ArrayList<>()).add(photoId);
        }

        private synchronized Map<PhotoCopyErrorCode, List<String>> take() {
            Map<PhotoCopyErrorCode, List<String>> taken = new EnumMap<>(photoIds);
            photoIds.clear();
            return taken;
        }
    }
}
