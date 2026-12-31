package vn.sunvibe.listing.core.application.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.usecase.EndedListingsPage;
import vn.sunvibe.listing.core.application.usecase.ListingAgreementEndUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingEvaluationUseCase;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.ListingConditions;
import vn.sunvibe.listing.core.domain.model.listing.PublicFingerprint;
import vn.sunvibe.listing.core.domain.model.photo.PhotoDisplayScope;
import vn.sunvibe.listing.core.domain.policy.listing.ListingDisplayPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.PublicationCandidate;
import vn.sunvibe.shared.outbox.EventOutboxPort;
import vn.sunvibe.shared.outbox.ListingChangedEvent;
import vn.sunvibe.shared.time.AppClock;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Use Case Implementation - one run of the listing job (listing-publish E06-S7c spec E06S7c-D2 to D5, D10; ADR-012
 * decision 6). Not {@code @Transactional}: it opens its own short transactions through a {@code TransactionTemplate}
 * (plan E06S7c-P3), so one chunk's failure never rolls back another. A run claims the one lease in its own read-write
 * transaction (another instance holding it ends the run at once: nothing is read or logged), then runs the archive pass
 * (listing-publish E06-S9 spec E06S9-D9: every unarchived listing whose agreement E05 answers ended is stored as archived
 * by the system's use case, whose methods open their own transactions), then walks the listings that
 * have a publication row in id-ordered pages, each page read in a read-only transaction and evaluated in its own
 * READ COMMITTED read-write chunk transaction, and releases the lease in a {@code finally}. A chunk reads its candidates
 * and their facts first (the set form of the display facts), then for each listing in id order decides whether the public
 * read would show it now, by its rule (listing-publish BR-11, listing BR-4: an unreadable fact is not visible, fail
 * closed), reads the KT-1 dates of the visible ones (listing-detail E07-S3 spec E07S3-D10), and for each listing whose
 * fingerprint (visible, data version, KT-1 date, the photo labels a visible page may show while photo publication is on:
 * listing-publish E06-S14 spec 5.6) differs from the stored one writes the new one
 * with the guarded write and appends the listing's signal, due now, whether or not the write wrote (LJ-23). A failed chunk
 * is counted and logged, and the walk goes on. The claim, a page read and the release are not caught (plan E06S7c-P4); a
 * release that fails after the walk failed is added to the walk's exception as suppressed.
 * Log lines are fixed codes with counts only: no id, code, value or exception message.
 */
@Service
public class ListingEvaluationService implements ListingEvaluationUseCase {

    /** ADR-012 decision 2: chunks of 250, the bound of E05's and property's set reads. */
    static final int CHUNK_SIZE = AdvertisingRightPort.MAX_PAIRS;
    /** Spec A-1: the lease outlives a run's expected time; a run that outlives it may be overtaken. */
    static final Duration LEASE = Duration.ofMinutes(1);
    /** ADR-012 decision 9: a run longer than 20 seconds is the upgrade trigger. */
    static final long SLOW_MILLIS = 20_000;

    private static final Logger LOG = LoggerFactory.getLogger(ListingEvaluationService.class);

    private final ListingDomainRepository listings;
    private final DisplayConditionsAssembler assembler;
    /** The KT-1 dates of a chunk's visible listings, in the chunk's transaction (listing-detail E07-S3 E07S3-D10). */
    private final VisitDateAssembler visitDates;
    /** The system archive's use case, whose methods open their own transactions (listing-publish E06-S9 E06S9-D9). */
    private final ListingAgreementEndUseCase agreementEnds;
    private final EventOutboxPort outbox;
    /** Whether a page may show photos at all (listing-publish E06-S14 spec 5.10). */
    private final PhotoPublicationSettings photoPublication;
    /** The claim, each chunk and the release: read-write, READ COMMITTED. */
    private final TransactionTemplate writes;
    /** The pages: read-only. */
    private final TransactionTemplate reads;
    private final int chunkSize;

    @Autowired
    public ListingEvaluationService(ListingDomainRepository listings, DisplayConditionsAssembler assembler,
                                    VisitDateAssembler visitDates, ListingAgreementEndUseCase agreementEnds,
                                    EventOutboxPort outbox, PhotoPublicationSettings photoPublication,
                                    TransactionTemplate transactions) {
        this(listings, assembler, visitDates, agreementEnds, outbox, photoPublication, transactions, CHUNK_SIZE);
    }

    /** The chunk size is a seam of the unit tests; production uses {@link #CHUNK_SIZE}. */
    ListingEvaluationService(ListingDomainRepository listings, DisplayConditionsAssembler assembler,
                             VisitDateAssembler visitDates, ListingAgreementEndUseCase agreementEnds,
                             EventOutboxPort outbox, PhotoPublicationSettings photoPublication,
                             TransactionTemplate transactions, int chunkSize) {
        if (chunkSize < 1 || chunkSize > CHUNK_SIZE) {
            throw new IllegalArgumentException("a chunk holds 1 to " + CHUNK_SIZE + " listings");
        }
        this.listings = listings;
        this.assembler = assembler;
        this.visitDates = visitDates;
        this.agreementEnds = agreementEnds;
        this.outbox = outbox;
        this.photoPublication = photoPublication;
        this.chunkSize = chunkSize;
        this.writes = new TransactionTemplate(transactions.getTransactionManager());
        this.writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.reads = new TransactionTemplate(transactions.getTransactionManager());
        this.reads.setReadOnly(true);
    }

    @Override
    public void runOnce() {
        runOnceAt(AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS));
    }

    /** One run at the time given, the seam of the unit tests (testing.md: AppClock is not a test seam). */
    void runOnceAt(Instant now) {
        String token = UUID.randomUUID().toString();
        Boolean claimed = writes.execute(status -> listings.claimEvaluationLease(token, now, now.plus(LEASE)));
        if (!Boolean.TRUE.equals(claimed)) {
            return;
        }
        // plan E06S7c-P5: an elapsed time, never compared with data
        long start = System.nanoTime();
        Counts counts = new Counts();
        Throwable failure = null;
        try {
            archivePass(now, counts);
            walk(now, counts);
        } catch (Throwable e) {
            failure = e;
            throw e;
        } finally {
            try {
                writes.executeWithoutResult(status -> listings.releaseEvaluationLease(token, now));
            } catch (RuntimeException releaseFailure) {
                // listing-publish E06-S9 spec E06S9-D15 (SV-340 item 4): the run's own failure is the one thrown
                if (failure == null) {
                    throw releaseFailure;
                }
                failure.addSuppressed(releaseFailure);
            } finally {
                log(counts, (System.nanoTime() - start) / 1_000_000);
            }
        }
    }

    /** ADR-012 decision 9: the upgrade trigger. */
    static boolean slow(long millis) {
        return millis > SLOW_MILLIS;
    }

    /**
     * listing-publish E06-S9 spec E06S9-D9: every unarchived listing whose agreement E05 answers ended, in pages of the
     * chunk size from no cursor (none is kept between runs), each page in the use case's read-only transaction and each
     * archive in its own read-write one. A failed archive is counted and the pass goes on; a failed page read is counted
     * and ends the pass for this run. The next page starts after the page's last id read, whatever its archive did.
     */
    private void archivePass(Instant now, Counts counts) {
        String after = null;
        while (true) {
            EndedListingsPage page;
            try {
                page = agreementEnds.endedAfter(after, chunkSize, now);
            } catch (RuntimeException e) {
                counts.archiveFailures++;
                return;
            }
            for (String listingId : page.endedListingIds()) {
                try {
                    if (agreementEnds.archiveIfEnded(listingId, now)) {
                        counts.archived++;
                    }
                } catch (RuntimeException e) {
                    // E06S9-D9: one listing's failure never holds back another; the next run tries it again
                    counts.archiveFailures++;
                }
            }
            if (!page.full() || page.lastIdOrNull() == null) {
                return;
            }
            after = page.lastIdOrNull();
        }
    }

    /** E06S7c-D2 steps 2 and 3: a page shorter than the chunk is the last; a failed chunk is counted and skipped. */
    private void walk(Instant now, Counts counts) {
        String after = null;
        while (true) {
            String cursor = after;
            List<String> page = reads.execute(status -> listings.findPublishedListingIdsAfter(cursor, chunkSize));
            if (page == null) {
                throw new IllegalStateException("a page read answered nothing");
            }
            counts.listings += page.size();
            if (!page.isEmpty()) {
                try {
                    ChunkResult result = writes.execute(status -> evaluate(page, now));
                    counts.changed += result.changed();
                    counts.unreadable += result.unreadable();
                } catch (RuntimeException e) {
                    // E06S7c-D2 step 3, SV-319 (2): one bad chunk never holds back the others; counts only
                    counts.failedChunks++;
                    LOG.warn("LISTING_EVALUATION_CHUNK_FAILED listings={} error={}", page.size(),
                            e.getClass().getSimpleName());
                }
            }
            if (page.size() < chunkSize) {
                return;
            }
            after = page.getLast();
        }
    }

    /**
     * E06S7c-D3 to D5, in the chunk's transaction: every read before any write, then per changed listing in id order its
     * guarded fingerprint write and its signal. The reads are the candidates, their display facts, and the KT-1 dates of
     * the visible ones in one read of survey (listing-detail E07-S3 spec E07S3-D10; none when no listing is visible or
     * none has a usable source); a failure of that read fails the chunk, as a failed set read does (E07S3-D8).
     *
     * <p>A listing shown now that its stored fingerprint held hidden, or with another KT-1 date, also gets the run's time
     * as its last public change (listing-detail E07-S4 spec E07S4-D7), before its fingerprint is written. Lock order:
     * per listing in id order its publication row, then its fingerprint, as an archive takes them; no command locks the
     * publication rows of two listings. Without a stored fingerprint nothing says that the data changed, so none is
     * marked.
     */
    private ChunkResult evaluate(List<String> page, Instant now) {
        List<PublicationCandidate> candidates = listings.findPublicationCandidates(page).stream()
                .sorted(Comparator.comparing(candidate -> candidate.row().listingId()))
                .toList();
        Map<String, FreshnessSummary> freshness = new HashMap<>();
        candidates.forEach(candidate -> freshness.put(candidate.row().listingId(), candidate.freshness()));
        List<ListingConditions> conditions = assembler.withoutLock(
                candidates.stream().map(PublicationCandidate::row).toList(), freshness, now);
        int unreadable = 0;
        boolean[] visible = new boolean[candidates.size()];
        List<ListingConditions> visibleEntries = new ArrayList<>();
        for (int index = 0; index < candidates.size(); index++) {
            ListingConditions entry = conditions.get(index);
            if (!entry.readable()) {
                unreadable++;
            }
            // listing-publish BR-11, listing BR-4: the public read's rule over the stored state and the published terms
            visible[index] = entry.readable() && ListingDisplayPolicy.liveReasons(entry.conditionsOrNull(),
                    candidates.get(index).publishedTerms(), now).isEmpty();
            if (visible[index]) {
                visibleEntries.add(entry);
            }
        }
        Map<String, LocalDate> datesOfVisible = visitDates.visitedOn(visibleEntries);
        int changed = 0;
        for (int index = 0; index < candidates.size(); index++) {
            PublicationCandidate candidate = candidates.get(index);
            String listingId = candidate.row().listingId();
            PhotoDisplayScope photos = visible[index] && photoPublication.publicationEnabled()
                    ? conditions.get(index).photos() : PhotoDisplayScope.NONE;
            PublicFingerprint current = new PublicFingerprint(visible[index], candidate.row().rowVersion(),
                    visible[index] ? datesOfVisible.get(listingId) : null, photos.interior(), photos.exterior());
            if (current.differsFrom(candidate.storedOrNull())) {
                if (publicChange(candidate.storedOrNull(), current)) {
                    listings.markPublicChanged(listingId, now);
                }
                listings.saveFingerprint(listingId, candidate.storedOrNull(), current, now);
                outbox.append(ListingChangedEvent.now(listingId));
                changed++;
            }
        }
        return new ChunkResult(changed, unreadable);
    }

    /**
     * E07S4-D7: shown now, and either last seen hidden or with another KT-1 date; a row version alone is internal, and so
     * are the photo labels while no public answer carries a photo (listing-publish E06-S14 spec 5.6, N-4).
     */
    private static boolean publicChange(PublicFingerprint storedOrNull, PublicFingerprint current) {
        return storedOrNull != null && current.visible() && (!storedOrNull.visible()
                || !Objects.equals(storedOrNull.visitedOnOrNull(), current.visitedOnOrNull()));
    }

    /** E06S7c-D10, E06S9-D9: counts only. */
    private static void log(Counts counts, long millis) {
        if (counts.archived + counts.archiveFailures > 0) {
            LOG.info("LISTING_ARCHIVE_RUN archived={} failed={}", counts.archived, counts.archiveFailures);
        }
        if (counts.changed + counts.unreadable + counts.failedChunks > 0) {
            LOG.info("LISTING_EVALUATION_RUN listings={} changed={} unreadable={} failedChunks={} millis={}",
                    counts.listings, counts.changed, counts.unreadable, counts.failedChunks, millis);
        }
        if (slow(millis)) {
            LOG.warn("LISTING_EVALUATION_SLOW millis={} listings={}", millis, counts.listings);
        }
    }

    /** The counts of one chunk that committed. */
    private record ChunkResult(int changed, int unreadable) {
    }

    /**
     * The counts of one run (plan E06S7c-P6): the ids the pages read, the changed and unreadable listings of chunks that
     * committed, the chunks that failed; the archive pass's archives stored and its failed archives and page reads
     * (E06S9-D9). Local to its run's thread.
     */
    private static final class Counts {

        private int listings;
        private int changed;
        private int unreadable;
        private int failedChunks;
        private int archived;
        private int archiveFailures;
    }
}
