package vn.sunvibe.listing.core.application.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.listing.core.application.shared.ListingPhotoClients;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings;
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
 * asked. A key whose form is not that of a listing photo's is never touched.
 */
@Service
public class ListingPhotoSweepService implements ListingPhotoSweepUseCase {

    private static final Logger log = LoggerFactory.getLogger(ListingPhotoSweepService.class);

    private static final int PHOTOS_PER_RUN = 500;
    private static final int KEYS_PER_PAGE = 1_000;
    private static final int PAGES_PER_RUN = 10;
    /** How far back the media step looks, so that its cost does not grow with the bucket. */
    private static final Duration MEDIA_WINDOW = Duration.ofHours(48);

    private final ListingPhotoDomainRepository photos;
    private final ListingPhotoJobDomainRepository jobs;
    private final ListingPhotoClients clients;
    private final ListingPhotoProcessingSettings settings;
    /** READ COMMITTED: each guarded update sees what a run has just committed. */
    private final TransactionTemplate transactions;
    private final InstantSource clock;
    /** The last key each paging step looked at, null at the beginning of its bucket; guarded by {@link #sweep()}. */
    private String sourcesAfterOrNull;
    private String variantsAfterOrNull;

    @Autowired
    public ListingPhotoSweepService(ListingPhotoDomainRepository photos, ListingPhotoJobDomainRepository jobs,
                                    ListingPhotoClients clients, ListingPhotoProcessingSettings settings,
                                    TransactionTemplate transactions) {
        this(photos, jobs, clients, settings, transactions, AppClock::currentUTC);
    }

    /** The clock is a seam of the tests; production uses {@link AppClock}. */
    public ListingPhotoSweepService(ListingPhotoDomainRepository photos, ListingPhotoJobDomainRepository jobs,
                                    ListingPhotoClients clients, ListingPhotoProcessingSettings settings,
                                    TransactionTemplate transactions, InstantSource clock) {
        this.photos = photos;
        this.jobs = jobs;
        this.clients = clients;
        this.settings = settings;
        this.transactions = new TransactionTemplate(transactions.getTransactionManager());
        this.transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
    }

    @Override
    public synchronized void sweep() {
        Pass pass = new Pass(clock.instant().truncatedTo(ChronoUnit.MICROS));
        step("photos that never finished", pass::endExpiredPhotos);
        step("sources that nothing names", pass::deleteUnnamedSources);
        step("copies that nothing names", pass::deleteUnnamedVariants);
        pass.report();
    }

    private static void step(String name, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            log.error("The sweep of the listing photos broke off at the {} ({})", name, e.getClass().getSimpleName());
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
                Set<String> named = photos.findWaitingSourceKeys(old, now);
                for (String key : old) {
                    if (!named.contains(key) && delete(Bucket.QUARANTINE, key)) {
                        sourcesDeleted++;
                    }
                }
                sourcesAfterOrNull = lastKeyOrNull(listed);
                if (sourcesAfterOrNull == null) {
                    return;
                }
            }
        }

        /** A photo's id starts with the time it was made, so the step begins at the first id of its window. */
        private void deleteUnnamedVariants() {
            String windowStart = PhotoObjectKeys.firstIdOf(now.minus(MEDIA_WINDOW));
            if (variantsAfterOrNull == null || variantsAfterOrNull.compareTo(windowStart) < 0) {
                variantsAfterOrNull = windowStart;
            }
            for (int page = 0; page < PAGES_PER_RUN; page++) {
                ObjectPage listed = clients.store().list(Bucket.MEDIA, "", variantsAfterOrNull, KEYS_PER_PAGE);
                Map<String, StoredVariant> old = oldKeys(listed, PhotoProcessingPolicy.ORPHAN_VARIANT_AGE,
                        PhotoObjectKeys::variantOf);
                Set<StoredVariant> recorded = photos.findVariantKeysOf(
                        old.values().stream().map(StoredVariant::photoId).distinct().toList());
                old.forEach((key, variant) -> {
                    if (!recorded.contains(variant) && delete(Bucket.MEDIA, key)) {
                        variantsDeleted++;
                    }
                });
                variantsAfterOrNull = lastKeyOrNull(listed);
                if (variantsAfterOrNull == null) {
                    return;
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

    /** Where the next page starts; null when this one was the last. */
    private static String lastKeyOrNull(ObjectPage listed) {
        return listed.truncated() && !listed.objects().isEmpty() ? listed.objects().getLast().key() : null;
    }
}
