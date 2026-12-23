package vn.sunvibe.listing.core.application.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.listing.core.application.shared.ListingPhotoClients;
import vn.sunvibe.listing.core.application.shared.PhotoHealthProbes;
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.application.shared.PhotoProcessingReadiness;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoProcessingUseCase;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhotoVariant;
import vn.sunvibe.listing.core.domain.model.photo.PhotoJobErrorCode;
import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRejectionReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.policy.photo.PhotoProcessingPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoJobDomainRepository;
import vn.sunvibe.listing.core.domain.repository.PhotoJobClaim;
import vn.sunvibe.media.processor.ImageNormalizer.NormalizeResult;
import vn.sunvibe.media.processor.ImageNormalizer.NormalizedVariant;
import vn.sunvibe.media.processor.ProcessorUnavailableException;
import vn.sunvibe.media.scan.MalwareScanner.ScanVerdict;
import vn.sunvibe.media.scan.ScannerSilentException;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.media.store.MediaObjectStore.PutOutcome;
import vn.sunvibe.media.store.MediaObjectStore.StoredObject;
import vn.sunvibe.media.store.StoreObjectNotFoundException;
import vn.sunvibe.media.store.StoreUnavailableException;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.time.AppClock;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * Use Case Implementation - one run of the photo processing (listing-publish US-3 AC-5, listing BR-9; ADR-013 decision
 * 3; E06-S12 spec 5.6). It claims one due job, reads the photo's source from the listing quarantine, compares it with
 * the record, detects its format, scans it, has the listing's processor make the three copies without metadata, stores
 * them and ends the photo.
 *
 * <p>It is not transactional on purpose (ADR-011): the claim, the read of the photo, each renewal of the lease, a retry
 * and the finish are short transactions, and none is open while the store, the scanner or the processor is asked. The
 * lease's token fences every change, so a run that lost its job commits nothing, deletes the copies it wrote and leaves
 * the source to who has the job now. A finish without an answer may stand: it deletes nothing. Logs hold the photo's id
 * and fixed codes, never a key, a hash or the text of an exception.
 *
 * <p>Each turn also gives the health of the intake its sign and runs the probes somebody asked for (E06-S13 spec 5.5); a
 * client that gave a run no answer asks for its own. A file that was refused asks for none.
 */
@Service
public class ListingPhotoProcessingService implements ListingPhotoProcessingUseCase {

    private static final Logger log = LoggerFactory.getLogger(ListingPhotoProcessingService.class);

    private final ListingPhotoDomainRepository photos;
    private final ListingPhotoJobDomainRepository jobs;
    private final ListingPhotoClients clients;
    private final PhotoProcessingReadiness readiness;
    private final PhotoHealthProbes probes;
    private final IdGenerator<String> ids;
    /** READ COMMITTED: the claim passes over a job another instance has just taken. */
    private final TransactionTemplate transactions;
    private final InstantSource clock;

    @Autowired
    public ListingPhotoProcessingService(ListingPhotoDomainRepository photos, ListingPhotoJobDomainRepository jobs,
                                         ListingPhotoClients clients, PhotoProcessingReadiness readiness,
                                         PhotoHealthProbes probes, IdGenerator<String> ids,
                                         TransactionTemplate transactions) {
        this(photos, jobs, clients, readiness, probes, ids, transactions, AppClock::currentUTC);
    }

    /** The clock is a seam of the tests; production uses {@link AppClock}. */
    public ListingPhotoProcessingService(ListingPhotoDomainRepository photos, ListingPhotoJobDomainRepository jobs,
                                         ListingPhotoClients clients, PhotoProcessingReadiness readiness,
                                         PhotoHealthProbes probes, IdGenerator<String> ids,
                                         TransactionTemplate transactions, InstantSource clock) {
        this.photos = photos;
        this.jobs = jobs;
        this.clients = clients;
        this.readiness = readiness;
        this.probes = probes;
        this.ids = ids;
        this.transactions = new TransactionTemplate(transactions.getTransactionManager());
        this.transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
    }

    @Override
    public boolean processNext() {
        Instant polledAt = now();
        // before the queue is looked at: a paused intake fills no queue, and its probes run all the same
        probes.poll(polledAt);
        probes.beat(polledAt);
        Instant now = now();
        if (!jobs.existsDue(now) || !readiness.open(now)) {
            return false;
        }
        // the probes may have taken their time
        Instant claimedAt = now();
        String token = ids.generateId();
        PhotoJobClaim claim = transactions.execute(status -> jobs.claimNext(claimedAt, token,
                PhotoProcessingPolicy.leaseEnd(claimedAt)).orElse(null));
        if (claim == null) {
            return false;
        }
        try {
            new Run(claim).process();
        } catch (RuntimeException e) {
            log.error("The processing of listing photo {} broke off in attempt {} ({}); its lease runs out",
                    claim.photoId(), claim.attempts(), e.getClass().getSimpleName());
        }
        return true;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /** What a run decided about its photo. */
    private sealed interface Outcome {
    }

    /** What ends a photo. */
    private sealed interface Ending extends Outcome {
    }

    private record Ready(List<ListingPhotoVariant> variants) implements Ending {
    }

    private record Rejected(PhotoRejectionReason reason) implements Ending {
    }

    private record Failed(PhotoJobErrorCode code) implements Ending {
    }

    /** Through no fault of the file; with the limits it has hit so far. */
    private record Retry(PhotoJobErrorCode code, int limitHits) implements Outcome {
    }

    /** Another run or the sweep has the job. */
    private record Lost() implements Outcome {
    }

    /** One claimed job, worked on outside any transaction. */
    private final class Run {

        private final PhotoJobClaim claim;
        private final String photoId;
        /** The keys this run asked the store to write. No other run writes them: each claim has its own attempt. */
        private final List<String> written = new ArrayList<>();

        private Run(PhotoJobClaim claim) {
            this.claim = claim;
            this.photoId = claim.photoId();
        }

        private void process() {
            ListingPhoto photo = transactions.execute(status -> photos.find(photoId).orElse(null));
            if (photo == null || photo.status() != PhotoStatus.RECEIVED) {
                transactions.executeWithoutResult(status -> jobs.finish(photoId, claim.leaseToken(),
                        PhotoJobErrorCode.NOT_WAITING, now()));
                log.info("Listing photo {} no longer waits for its processing", photoId);
                return;
            }
            switch (outcomeOf(photo)) {
                case Ending ending -> finish(ending, photo);
                case Retry retry -> {
                    silentClient(retry.code()).ifPresent(client -> probes.failed(client, now()));
                    retry(retry, photo);
                }
                case Lost lost -> drop();
            }
        }

        private Outcome outcomeOf(ListingPhoto photo) {
            if (PhotoProcessingPolicy.attemptsUsedUp(claim.attempts())) {
                return new Failed(PhotoJobErrorCode.ATTEMPTS_USED_UP);
            }
            if (PhotoProcessingPolicy.sourceTooOld(photo.receivedAtOrNull(), now())) {
                return new Failed(PhotoJobErrorCode.SOURCE_EXPIRED);
            }
            byte[] source;
            try {
                source = read(photo);
            } catch (StoreObjectNotFoundException e) {
                return new Failed(PhotoJobErrorCode.SOURCE_MISSING);
            } catch (StoreUnavailableException | IOException e) {
                return new Retry(PhotoJobErrorCode.STORE_UNAVAILABLE, claim.limitHits());
            }
            if (source.length != photo.sizeBytes() || !sha256(source).equals(photo.contentSha256())) {
                log.error("The source of listing photo {} is not the file that was received", photoId);
                return new Failed(PhotoJobErrorCode.SOURCE_HASH_MISMATCH);
            }
            return check(source).orElseGet(() -> normalizeAndStore(source));
        }

        /** At most one byte more than the record says, so an object that is not the photo's never fills the memory. */
        private byte[] read(ListingPhoto photo) throws IOException {
            try (StoredObject object = clients.store().get(Bucket.QUARANTINE, photo.quarantineKeyOrNull())) {
                byte[] source = object.content().readNBytes(Math.toIntExact(photo.sizeBytes()) + 1);
                if (source.length > photo.sizeBytes()) {
                    // closing alone would read the rest of the object first
                    object.abort().run();
                }
                return source;
            }
        }

        /** The format and the scan; empty when the processor may open the file. */
        private Optional<Outcome> check(byte[] source) {
            try {
                if (clients.normalizer().detect(stream(source), source.length).isEmpty()) {
                    return Optional.of(new Rejected(PhotoRejectionReason.UNSUPPORTED_FORMAT));
                }
            } catch (ProcessorUnavailableException e) {
                return Optional.of(unanswered(PhotoJobErrorCode.PROCESSOR_UNAVAILABLE));
            }
            if (!renew()) {
                return Optional.of(new Lost());
            }
            ScanVerdict verdict;
            try {
                verdict = clients.scanner().scan(stream(source));
            } catch (ScannerSilentException e) {
                return Optional.of(unanswered(PhotoJobErrorCode.SCANNER_SILENT));
            }
            return switch (verdict.kind()) {
                case CLEAN -> Optional.empty();
                case FOUND -> {
                    log.warn("The scanner found malware in listing photo {}", photoId);
                    yield Optional.of(new Rejected(PhotoRejectionReason.MALWARE_DETECTED));
                }
                case PER_FILE_CONDITION -> Optional.of(limitHit(
                        PhotoProcessingPolicy.scanConditionFinal(claim.limitHits()), PhotoJobErrorCode.SCAN_CONDITION,
                        PhotoRejectionReason.SCAN_LIMIT_EXCEEDED));
            };
        }

        private Outcome normalizeAndStore(byte[] source) {
            if (!renew()) {
                return new Lost();
            }
            NormalizeResult result;
            try {
                result = clients.normalizer().normalize(stream(source), source.length);
            } catch (ProcessorUnavailableException e) {
                return unanswered(PhotoJobErrorCode.PROCESSOR_UNAVAILABLE);
            }
            return switch (result) {
                case NormalizeResult.Normalized normalized -> store(normalized.variants());
                case NormalizeResult.Rejected rejected -> new Rejected(PhotoRejectionReason.of(rejected.reason()));
                case NormalizeResult.LimitHit hit -> limitHit(
                        PhotoProcessingPolicy.processorLimitFinal(claim.limitHits()),
                        PhotoJobErrorCode.PROCESSOR_LIMIT, PhotoRejectionReason.UNREADABLE);
                case NormalizeResult.Failed failed -> new Failed(PhotoJobErrorCode.PROCESSOR_OUTPUT_REFUSED);
            };
        }

        /** Create-only: a key that exists is an answer the store must not give, so the attempt starts over. */
        private Outcome store(List<NormalizedVariant> normalized) {
            if (!renew()) {
                return new Lost();
            }
            Instant storedAt = now();
            List<ListingPhotoVariant> variants = new ArrayList<>();
            try {
                for (NormalizedVariant variant : normalized) {
                    byte[] jpeg = variant.jpeg();
                    String key = PhotoObjectKeys.variant(photoId, claim.attempts(), variant.kind());
                    // noted before the put: an object may be there although the answer was lost
                    written.add(key);
                    if (clients.store().putCreateOnly(Bucket.MEDIA, key, stream(jpeg), jpeg.length)
                            != PutOutcome.CREATED) {
                        return new Retry(PhotoJobErrorCode.STORE_UNAVAILABLE, claim.limitHits());
                    }
                    variants.add(new ListingPhotoVariant(variant.kind(), claim.attempts(), sha256(jpeg), jpeg.length,
                            variant.width(), variant.height(), clients.normalizer().processorVersion(), storedAt));
                }
            } catch (StoreUnavailableException e) {
                return new Retry(PhotoJobErrorCode.STORE_UNAVAILABLE, claim.limitHits());
            }
            return new Ready(variants);
        }

        /** The scanner or the processor was silent: the next claim asks its probe first. */
        private Retry unanswered(PhotoJobErrorCode code) {
            readiness.dropPass();
            return new Retry(code, claim.limitHits());
        }

        private Outcome limitHit(boolean last, PhotoJobErrorCode code, PhotoRejectionReason reason) {
            return last ? new Rejected(reason) : new Retry(code, claim.limitHits() + 1);
        }

        /** Moves the lease's end before a step that takes its time; false when the job is no longer this run's. */
        private boolean renew() {
            Instant now = now();
            return Boolean.TRUE.equals(transactions.execute(status -> jobs.renew(photoId, claim.leaseToken(),
                    PhotoProcessingPolicy.leaseEnd(now), now)));
        }

        /** The photo waits on with its source; after the last attempt it has failed. */
        private void retry(Retry retry, ListingPhoto photo) {
            Instant now = now();
            Optional<Instant> dueAt = PhotoProcessingPolicy.retryAt(claim.attempts(), now);
            if (dueAt.isEmpty()) {
                finish(new Failed(retry.code()), photo);
                return;
            }
            deleteWritten();
            boolean waiting = Boolean.TRUE.equals(transactions.execute(status -> jobs.retry(photoId,
                    claim.leaseToken(), dueAt.get(), retry.code(), retry.limitHits(), now)));
            if (waiting) {
                log.info("Listing photo {} is tried again after attempt {} ({})", photoId, claim.attempts(),
                        retry.code());
            } else {
                drop();
            }
        }

        /**
         * The outcome, committed once: the job by its token first, then the photo. The time is taken again, since the run
         * itself may have carried the source past its age.
         */
        private void finish(Ending decided, ListingPhoto photo) {
            Instant finishedAt = now();
            Ending ending = decided instanceof Ready
                    && PhotoProcessingPolicy.sourceTooOld(photo.receivedAtOrNull(), finishedAt)
                    ? new Failed(PhotoJobErrorCode.SOURCE_EXPIRED) : decided;
            boolean ended = Boolean.TRUE.equals(transactions.execute(status -> jobs.finish(photoId,
                    claim.leaseToken(), ending instanceof Failed failed ? failed.code() : null, finishedAt)
                    && end(ending, finishedAt)));
            if (!ended) {
                drop();
                return;
            }
            switch (ending) {
                case Ready ready -> log.info("Listing photo {} is ready after attempt {}", photoId, claim.attempts());
                case Rejected rejected -> {
                    log.info("Listing photo {} was rejected ({})", photoId, rejected.reason());
                    deleteWritten();
                }
                case Failed failed -> {
                    log.warn("Listing photo {} failed in attempt {} ({})", photoId, claim.attempts(), failed.code());
                    deleteWritten();
                }
            }
            delete(Bucket.QUARANTINE, photo.quarantineKeyOrNull());
        }

        private boolean end(Ending ending, Instant finishedAt) {
            return switch (ending) {
                case Ready ready -> photos.finishReady(photoId, finishedAt, ready.variants());
                case Rejected rejected -> photos.finishRejected(photoId, rejected.reason(), finishedAt);
                case Failed failed -> photos.finishFailed(photoId, finishedAt);
            };
        }

        /** Fenced out: what this run wrote goes, the source is not its to delete. */
        private void drop() {
            log.warn("The processing of listing photo {} lost its job in attempt {}; its work is dropped", photoId,
                    claim.attempts());
            deleteWritten();
        }

        private void deleteWritten() {
            written.forEach(key -> delete(Bucket.MEDIA, key));
            written.clear();
        }

        /** An object that stays is private and named by nothing until the sweep takes it. */
        private void delete(Bucket bucket, String key) {
            try {
                clients.store().delete(bucket, key);
            } catch (RuntimeException e) {
                log.warn("An object of listing photo {} could not be deleted ({})", photoId,
                        e.getClass().getSimpleName());
            }
        }
    }

    /** Which client the health of the intake hears about (E06-S13 spec 5.5); none when a limit of the file was hit. */
    private static Optional<PhotoPauseReason> silentClient(PhotoJobErrorCode code) {
        return switch (code) {
            case STORE_UNAVAILABLE -> Optional.of(PhotoPauseReason.STORE);
            case SCANNER_SILENT -> Optional.of(PhotoPauseReason.SCANNER);
            case PROCESSOR_UNAVAILABLE -> Optional.of(PhotoPauseReason.PROCESSOR);
            default -> Optional.empty();
        };
    }

    /** Every call gets a new stream over the one copy in memory. */
    private static InputStream stream(byte[] bytes) {
        return new ByteArrayInputStream(bytes);
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java platform provides SHA-256", e);
        }
    }
}
