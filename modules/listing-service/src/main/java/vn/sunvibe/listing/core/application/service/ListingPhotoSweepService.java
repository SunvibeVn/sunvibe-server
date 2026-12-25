package vn.sunvibe.listing.core.application.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.listing.core.application.shared.ListingPhotoClients;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings;
import vn.sunvibe.listing.core.application.shared.PhotoHealthProbes;
import vn.sunvibe.listing.core.application.shared.PhotoHealthProbes.ProbeRun;
import vn.sunvibe.listing.core.application.shared.PhotoHealthProbes.SweepOutcome;
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoSweepUseCase;
import vn.sunvibe.listing.core.domain.model.photo.PhotoJobErrorCode;
import vn.sunvibe.listing.core.domain.policy.photo.PhotoProcessingPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository.ReceivedSource;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository.StoredVariant;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoJobDomainRepository;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.media.store.MediaObjectStore.ListedObject;
import vn.sunvibe.media.store.MediaObjectStore.ObjectPage;
import vn.sunvibe.shared.time.AppClock;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Use Case Implementation - the sweep behind the processing of listing photos (ADR-011, ADR-013 decision 3; E06-S12 spec
 * 5.8). Its three steps do not depend on each other: photos that never finished end as FAILED, quarantine objects that no
 * waiting photo and no running upload names go, and media objects that no recorded copy names go. An orphan comes only
 * from a crash between a write and its row, or from a delete that failed.
 *
 * <p>It runs with the processing on or off, so switching that off leaves no source behind. Two instances may sweep at
 * once: every step is a guarded update or a delete that may find nothing. No transaction is open while the store is
 * asked. A key whose form is not that of a listing photo's is never touched, and {@link ListingPhotoOrphanGuard} keeps the
 * copies when so many have no row that the database is in doubt.
 *
 * <p>Around the steps it feeds the health of the intake (E06-S13 spec 5.5): the failures counted before, the probes
 * after, and what it saw itself. {@link PhotoHealthProbes} decides what that means and never throws.
 */
@Service
public class ListingPhotoSweepService implements ListingPhotoSweepUseCase {

    private static final Logger log = LoggerFactory.getLogger(ListingPhotoSweepService.class);

    private static final int PHOTOS_PER_RUN = 500;
    private static final int KEYS_PER_PAGE = ListingPhotoOrphanGuard.KEYS_PER_PAGE;
    private static final int PAGES_PER_RUN = 10;

    private final ListingPhotoDomainRepository photos;
    private final ListingPhotoJobDomainRepository jobs;
    private final ListingPhotoClients clients;
    private final ListingPhotoProcessingSettings settings;
    private final PhotoHealthProbes probes;
    /** READ COMMITTED: each guarded update sees what a run has just committed. */
    private final TransactionTemplate transactions;
    private final ListingPhotoOrphanGuard orphanGuard;
    private final InstantSource clock;
    /** The last key each paging step looked at, null at the beginning of its bucket; guarded by {@link #sweep()}. */
    private String sourcesAfterOrNull;
    private String variantsAfterOrNull;
    /** Guarded as the cursors are. */
    private final Overdue sourcesOverdue = new Overdue();
    private final Overdue variantsOverdue = new Overdue();

    @Autowired
    public ListingPhotoSweepService(ListingPhotoDomainRepository photos, ListingPhotoJobDomainRepository jobs,
                                    ListingPhotoClients clients, ListingPhotoProcessingSettings settings,
                                    PhotoHealthProbes probes, TransactionTemplate transactions,
                                    ListingPhotoOrphanGuard orphanGuard) {
        this(photos, jobs, clients, settings, probes, transactions, orphanGuard, AppClock::currentUTC);
    }

    /** The clock is a seam of the tests; production uses {@link AppClock}. */
    public ListingPhotoSweepService(ListingPhotoDomainRepository photos, ListingPhotoJobDomainRepository jobs,
                                    ListingPhotoClients clients, ListingPhotoProcessingSettings settings,
                                    PhotoHealthProbes probes, TransactionTemplate transactions,
                                    ListingPhotoOrphanGuard orphanGuard, InstantSource clock) {
        this.photos = photos;
        this.jobs = jobs;
        this.clients = clients;
        this.settings = settings;
        this.probes = probes;
        this.transactions = new TransactionTemplate(transactions.getTransactionManager());
        this.transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.orphanGuard = orphanGuard;
        this.clock = clock;
    }

    @Override
    public synchronized void sweep() {
        long failuresAtStart = probes.failuresSoFar();
        Pass pass = new Pass(now());
        // each step runs, whatever became of the one before it
        boolean photosDone = step("photos that never finished", pass::endExpiredPhotos);
        boolean sourcesDone = step("sources that nothing names", pass::deleteUnnamedSources);
        boolean variantsDone = step("copies that nothing names", pass::deleteUnnamedVariants);
        pass.report();
        ProbeRun probed = probes.runAll(now());
        probes.finishSweep(new SweepOutcome(failuresAtStart, photosDone && sourcesDone && variantsDone, probed,
                sourcesOverdue.count(), variantsOverdue.count()), now());
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /** Whether the step came to its end. */
    private static boolean step(String name, Runnable work) {
        try {
            work.run();
            return true;
        } catch (RuntimeException e) {
            log.error("The sweep of the listing photos broke off at the {} ({})", name, e.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * The objects of one bucket that should be gone by now and could not be deleted. A step goes through its bucket in
     * rounds that may take several sweeps, so the last whole round counts until the running one has found more or is over.
     */
    private static final class Overdue {

        private int lastRound;
        private int thisRound;

        private void add() {
            thisRound++;
        }

        private void endRound() {
            lastRound = thisRound;
            thisRound = 0;
        }

        private int count() {
            return Math.max(lastRound, thisRound);
        }
    }

    /** One sweep, at one time, and what it did. */
    private final class Pass {

        private final Instant now;
        private int photosEnded;
        private int sourcesDeleted;
        private int variantsDeleted;
        private int deletesFailed;

        private Pass(Instant now) {
            this.now = now;
        }

        /** The run that held a photo finds its job closed and drops its work; a photo that ended meanwhile is its. */
        private void endExpiredPhotos() {
            Instant bound = now.minus(PhotoProcessingPolicy.MAX_SOURCE_AGE);
            for (ReceivedSource source : photos.findReceivedBefore(bound, PHOTOS_PER_RUN)) {
                boolean ended = Boolean.TRUE.equals(transactions.execute(status -> {
                    jobs.close(source.photoId(), PhotoJobErrorCode.SOURCE_EXPIRED, now);
                    return photos.finishFailed(source.photoId(), now);
                }));
                if (ended) {
                    photosEnded++;
                    delete(Bucket.QUARANTINE, source.quarantineKey());
                }
            }
        }

        private void deleteUnnamedSources() {
            for (int page = 0; page < PAGES_PER_RUN; page++) {
                ObjectPage listed = clients.store().list(Bucket.QUARANTINE, "", sourcesAfterOrNull, KEYS_PER_PAGE);
                Set<String> old = oldKeys(listed, PhotoProcessingPolicy.ORPHAN_SOURCE_AGE, PhotoObjectKeys::sourceOf)
                        .keySet();
                Set<String> overdue = oldKeys(listed, PhotoProcessingPolicy.SOURCE_OVERDUE_AGE,
                        PhotoObjectKeys::sourceOf).keySet();
                Set<String> named = photos.findWaitingSourceKeys(old, now);
                for (String key : old) {
                    if (named.contains(key)) {
                        continue;
                    }
                    if (delete(Bucket.QUARANTINE, key)) {
                        sourcesDeleted++;
                    } else if (overdue.contains(key)) {
                        sourcesOverdue.add();
                    }
                }
                sourcesAfterOrNull = ListingPhotoOrphanGuard.lastKeyOrNull(listed);
                if (sourcesAfterOrNull == null) {
                    sourcesOverdue.endRound();
                    return;
                }
            }
        }

        /**
         * A photo's id starts with the time it was made, so the step begins at the first id of its window. The copies are
         * found first and deleted after (SV-396): a part of the round that breaks off deletes nothing and is read again.
         */
        private void deleteUnnamedVariants() {
            String windowStart = PhotoObjectKeys.firstIdOf(now.minus(ListingPhotoOrphanGuard.MEDIA_WINDOW));
            String after = variantsAfterOrNull == null || variantsAfterOrNull.compareTo(windowStart) < 0 ? windowStart
                    : variantsAfterOrNull;
            Map<String, StoredVariant> unnamed = new LinkedHashMap<>();
            Set<String> overdue = new HashSet<>();
            for (int page = 0; page < PAGES_PER_RUN && after != null; page++) {
                ObjectPage listed = clients.store().list(Bucket.MEDIA, "", after, KEYS_PER_PAGE);
                unnamed.putAll(orphanGuard.unnamed(ListingPhotoOrphanGuard.oldCopies(listed.objects(), now)));
                overdue.addAll(oldKeys(listed, PhotoProcessingPolicy.VARIANT_OVERDUE_AGE, PhotoObjectKeys::variantOf)
                        .keySet());
                after = ListingPhotoOrphanGuard.lastKeyOrNull(listed);
            }
            if (!unnamed.isEmpty()) {
                deleteUnlessStopped(unnamed, overdue);
            }
            variantsAfterOrNull = after;
            if (after == null) {
                variantsOverdue.endRound();
            }
        }

        /** Copies that the stop holds back count as overdue at once, so that the intake pauses. */
        private void deleteUnlessStopped(Map<String, StoredVariant> unnamed, Set<String> overdue) {
            boolean stopped = orphanGuard.stops(now);
            // the look took its time: a copy whose row is back by now stays
            for (String key : orphanGuard.unnamed(unnamed).keySet()) {
                if (stopped) {
                    variantsOverdue.add();
                } else if (delete(Bucket.MEDIA, key)) {
                    variantsDeleted++;
                } else if (overdue.contains(key)) {
                    variantsOverdue.add();
                }
            }
        }

        /** The keys of the page that have the form and whose object is at least that old, each with what it names. */
        private <T> Map<String, T> oldKeys(ObjectPage listed, Duration age, Function<String, Optional<T>> form) {
            Instant bound = now.minus(age);
            Map<String, T> old = new LinkedHashMap<>();
            for (ListedObject object : listed.objects()) {
                if (object.lastModified() != null && !object.lastModified().isAfter(bound)) {
                    form.apply(object.key()).ifPresent(named -> old.put(object.key(), named));
                }
            }
            return old;
        }

        /** One object that stays keeps nothing else from going; a later sweep tries it again. */
        private boolean delete(Bucket bucket, String key) {
            try {
                clients.store().delete(bucket, key);
                return true;
            } catch (RuntimeException e) {
                deletesFailed++;
                return false;
            }
        }

        /** Counts only: a key is private, and an id says nothing the count does not. */
        private void report() {
            if (photosEnded > 0 && settings.processingEnabled()) {
                log.error("{} listing photos waited {} minutes for their processing, which is on; they failed",
                        photosEnded, PhotoProcessingPolicy.MAX_SOURCE_AGE.toMinutes());
            }
            if (photosEnded + sourcesDeleted + variantsDeleted + deletesFailed > 0) {
                log.info("The sweep of the listing photos ended {} that never finished, deleted {} sources and {}"
                        + " copies that nothing names, and could not delete {} objects", photosEnded, sourcesDeleted,
                        variantsDeleted, deletesFailed);
            }
        }
    }
}
