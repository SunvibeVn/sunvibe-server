package vn.sunvibe.survey.core.application.service.media;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.core.application.shared.media.MediaClock;
import vn.sunvibe.survey.core.application.shared.media.MediaIncidentRecorder;
import vn.sunvibe.media.store.MediaObjectStore;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.media.store.MediaObjectStore.ListedObject;
import vn.sunvibe.media.store.MediaObjectStore.ObjectPage;
import vn.sunvibe.survey.core.application.shared.external.media.MediaProbeRequests;
import vn.sunvibe.media.store.StoreUnavailableException;
import vn.sunvibe.survey.core.domain.model.media.ListingRun;
import vn.sunvibe.survey.core.domain.model.media.MediaIncidentKind;
import vn.sunvibe.survey.core.domain.model.media.PauseReason;
import vn.sunvibe.survey.core.domain.repository.media.IntakeHealthRepository;
import vn.sunvibe.survey.core.domain.repository.media.SurveyMediaListingRunDomainRepository;

/**
 * The daily full listing of {@code media/} (survey-media spec 4.4 step 4, A-18): one run at a time with a lease; pages
 * of at most 1,000 keys from the run's stored key, listed and deleted outside any transaction, each page's progress
 * written by a fenced update, so a killed run resumes and a fenced-out runner stops. It deletes orphans as the sweep
 * does (no stored variant row, over 60 minutes), after {@link MediaOrphanGuard} judged the whole of {@code media/}, and
 * each page again: once an object must be held the run deletes no more and counts them all as not deleted. An orphan over 24
 * hours, and every orphan the stop keeps, opens or counts in ORPHAN_OVERDUE and pauses intake once its page's progress
 * is written; the orphans it could not delete stay counted in the run, which blocks a resume (A-18), and a failed
 * listing or delete asks for a store probe. A run open over 24 hours is abandoned with an ids-only error log. Its
 * duration is logged (an upgrade trigger, survey-media spec 4.12).
 */
@Service
public class MediaFullListingJob {

    static final Duration LEASE = Duration.ofMinutes(5);
    static final Duration DAILY = Duration.ofHours(24);
    static final Duration ABANDON_AFTER = Duration.ofHours(24);
    static final Duration ORPHAN_OVERDUE = Duration.ofHours(24);
    /** Orphans logged by id per page when deletes fail; the page's count follows (migration re-review Minor 2). */
    private static final int LOGGED_PER_PAGE = 10;

    private static final Logger log = LoggerFactory.getLogger(MediaFullListingJob.class);

    private final SurveyMediaListingRunDomainRepository runs;
    private final MediaOrphanGuard orphanGuard;
    private final MediaObjectStore store;
    private final MediaIncidentRecorder incidents;
    private final IntakeHealthRepository health;
    private final MediaClock clock;
    private final IdGenerator<String> ulids;
    private final MediaProbeRequests probes;

    public MediaFullListingJob(SurveyMediaListingRunDomainRepository runs, MediaOrphanGuard orphanGuard,
                               MediaObjectStore store, MediaIncidentRecorder incidents, IntakeHealthRepository health,
                               MediaClock clock, @Qualifier("Ulid") IdGenerator<String> ulids,
                               MediaProbeRequests probes) {
        this.runs = runs;
        this.orphanGuard = orphanGuard;
        this.store = store;
        this.incidents = incidents;
        this.health = health;
        this.clock = clock;
        this.ulids = ulids;
        this.probes = probes;
    }

    /** The scheduled poll: a failing run is logged; its lease runs out and the next poll resumes it. */
    public void runQuietly() {
        try {
            runOnce();
        } catch (RuntimeException e) {
            log.error("The survey media full listing stopped a run", e);
        }
    }

    /** Abandons stale runs, then resumes the open run or starts the daily one; false when nothing was due. */
    public synchronized boolean runOnce() {
        Instant now = clock.now();
        List<Long> abandoned = runs.abandonStartedBefore(now.minus(ABANDON_AFTER), now);
        if (!abandoned.isEmpty()) {
            log.error("Survey media full listing run(s) {} abandoned after 24 hours", abandoned);
        }
        String token = ulids.generateId();
        Optional<ListingRun> run = runs.leaseOpen(token, now.plus(LEASE), now);
        if (run.isEmpty()) {
            run = runs.startIfDue(token, now.plus(LEASE), now.minus(DAILY), now);
        }
        if (run.isEmpty()) {
            return false;
        }
        list(run.get(), token);
        return true;
    }

    private void list(ListingRun run, String token) {
        long started = System.nanoTime();
        String after = run.startAfterKeyOrNull();
        // one entry per photo, not per variant key (migration re-review of SV-069)
        Set<String> overdue = new LinkedHashSet<>();
        // SV-213: null until the first orphan, then judged once, before the first delete of this lease
        Judgement judgement = null;
        while (true) {
            Instant now = clock.now();
            ObjectPage page;
            try {
                page = store.list(Bucket.MEDIA, "media/", after, MediaOrphanGuard.PAGE);
            } catch (StoreUnavailableException e) {
                couldNotList(run, e);
                return;
            }
            MediaOrphanGuard.Judged judged = orphanGuard.judge(page, now);
            List<ListedObject> orphans = judged.orphans();
            int overdueBefore = overdue.size();
            if (judgement == null && !orphans.isEmpty()) {
                try {
                    judgement = judgeBucket(run, token, after, now);
                } catch (StoreUnavailableException e) {
                    couldNotList(run, e);
                    // nothing was deleted and this page is read again later; what is overdue is known all the same
                    addOverdue(overdue, orphans, now);
                    recordOverdue(overdue, overdueBefore);
                    return;
                }
            }
            if (judgement == Judgement.LEASE_LOST) {
                leaseLost(run);
                return;
            }
            if (judgement == Judgement.DELETE && !orphans.isEmpty()) {
                // the rows are read again right before the delete: judging takes minutes, and a restore under a running
                // API can change what this page's orphans are, or leave a later page without rows
                judged = orphanGuard.judge(page, now);
                orphans = judged.orphans();
                judgement = orphanGuard.stops(judged.held().size(), 0) ? Judgement.STOP : Judgement.DELETE;
            }
            addOverdue(overdue, orphans, now);
            addOverdue(overdue, judged.waiting(), now);
            int waitingOverdue = countOverdue(judged.waiting(), now);
            if (waitingOverdue > 0) {
                log.warn("Survey media full listing run {}: {} object(s) of photos whose check did not succeed go 12 hours"
                        + " after it ended", run.id(), waitingOverdue);
            }
            int undeleted;
            if (judgement == Judgement.STOP) {
                orphans.forEach(orphan -> overdue.add(MediaOrphanGuard.photoIdOf(orphan.key())));
                undeleted = orphans.size();
            } else {
                undeleted = delete(run, orphans);
            }
            // kept past their 24 hours: the next run's end decides about the pause
            undeleted += waitingOverdue;
            String last = page.objects().isEmpty() ? after : page.objects().get(page.objects().size() - 1).key();
            if (!runs.progress(run.id(), token, last, page.objects().size(), undeleted, clock.now().plus(LEASE))) {
                leaseLost(run);
                return;
            }
            // survey-media spec A-18, survey-media BR-18: recorded with the page that found them, so a run that stops
            // later keeps the record
            recordOverdue(overdue, overdueBefore);
            after = last;
            if (!page.truncated() || page.objects().isEmpty()) {
                break;
            }
        }
        Instant now = clock.now();
        if (runs.finish(run.id(), token, now)) {
            log.info("Survey media full listing run {} listed to the end in {} ms", run.id(),
                    Duration.ofNanos(System.nanoTime() - started).toMillis());
        }
    }

    /**
     * A read-only pass over the whole of {@code media/}, whatever key the run resumes from. Each page renews the lease
     * and moves no key.
     */
    private Judgement judgeBucket(ListingRun run, String token, String after, Instant now) {
        AtomicLong held = new AtomicLong();
        AtomicLong released = new AtomicLong();
        boolean leased = orphanGuard.eachPage(null, now, page -> {
            held.addAndGet(page.held().size());
            released.addAndGet(page.released());
            return runs.progress(run.id(), token, after, 0, 0, clock.now().plus(LEASE));
        });
        if (!leased) {
            return Judgement.LEASE_LOST;
        }
        return orphanGuard.stops(held.get(), released.get()) ? Judgement.STOP : Judgement.DELETE;
    }

    /** Deletes the orphans of a page; returns how many stayed. */
    private int delete(ListingRun run, List<ListedObject> orphans) {
        int undeleted = 0;
        for (ListedObject orphan : orphans) {
            try {
                store.delete(Bucket.MEDIA, orphan.key());
            } catch (StoreUnavailableException e) {
                if (undeleted == 0) {
                    probes.requestStoreProbe();
                }
                undeleted++;
                if (undeleted <= LOGGED_PER_PAGE) {
                    // migration review I-2: which photo's objects stayed, by id and code only (never the key)
                    log.warn("Survey media full listing run {} could not delete an orphan of photo {} ({})",
                            run.id(), MediaOrphanGuard.photoIdOf(orphan.key()), e.code());
                }
            }
        }
        if (undeleted > LOGGED_PER_PAGE) {
            log.warn("Survey media full listing run {} could not delete {} orphans on this page; the first {} are"
                    + " logged", run.id(), undeleted, LOGGED_PER_PAGE);
        }
        return undeleted;
    }

    /** The photos whose orphans on this page are over 24 hours. */
    private static void addOverdue(Set<String> overdue, List<ListedObject> orphans, Instant now) {
        for (ListedObject orphan : orphans) {
            if (isOverdue(orphan, now)) {
                overdue.add(MediaOrphanGuard.photoIdOf(orphan.key()));
            }
        }
    }

    private static int countOverdue(List<ListedObject> orphans, Instant now) {
        return (int) orphans.stream().filter(orphan -> isOverdue(orphan, now)).count();
    }

    private static boolean isOverdue(ListedObject orphan, Instant now) {
        return !orphan.lastModified().isAfter(now.minus(ORPHAN_OVERDUE));
    }

    private void recordOverdue(Set<String> overdue, int before) {
        if (overdue.size() == before) {
            return;
        }
        // the pause first: a failed incident write must not skip it
        Instant recorded = clock.now();
        health.recordFailure(PauseReason.DELETION_OVERDUE, true, recorded);
        incidents.overdue(MediaIncidentKind.ORPHAN_OVERDUE, recorded, new ArrayList<>(overdue), recorded);
    }

    /** survey-media spec A-18: a store failure asks for a store probe. */
    private void couldNotList(ListingRun run, StoreUnavailableException e) {
        probes.requestStoreProbe();
        log.warn("Survey media full listing run {} could not list ({}); it resumes later", run.id(), e.code());
    }

    private static void leaseLost(ListingRun run) {
        log.warn("Survey media full listing run {} lost its lease; another runner goes on", run.id());
    }

    /** What the pass before the first delete found (SV-213). */
    private enum Judgement { DELETE, STOP, LEASE_LOST }
}
