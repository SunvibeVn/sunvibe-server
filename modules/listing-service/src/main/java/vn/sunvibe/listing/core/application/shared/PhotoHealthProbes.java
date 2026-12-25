package vn.sunvibe.listing.core.application.shared;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.listing.core.domain.model.photo.PhotoIntakeHealth;
import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoJobDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoReadCountDomainRepository;
import vn.sunvibe.listing.core.domain.repository.PhotoIntakeHealthDomainRepository;
import vn.sunvibe.media.common.ProbeResult;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.media.store.StoreUnavailableException;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * The probes of listing's own store, scanner and processor, and the only writer of the health row of the photo intake
 * (ADR-013 decision 2; listing-publish E06-S13 spec 5.5). A wrong answer pauses the intake at once, an answer that does
 * not come on the second in a row. A sweep names one reason for a pause, and only a clean sweep that saw every failure
 * ends it.
 *
 * <p>No method throws: a row that cannot be read or written leaves a line in the log, and whoever asked goes on. No
 * transaction is open while a client is asked. One probe runs at a time in this instance: {@link #runAll} and
 * {@link #finishSweep} wait for it, {@link #poll} gives up. The lines name codes and counts, never a key or the text of an
 * exception.
 */
@Component
public final class PhotoHealthProbes {

    private static final Logger log = LoggerFactory.getLogger(PhotoHealthProbes.class);

    /** In the order they run and are named; each is known by the reason of the pause it brings. */
    private static final List<PhotoPauseReason> PROBES = List.of(PhotoPauseReason.STORE, PhotoPauseReason.SCANNER,
            PhotoPauseReason.PROCESSOR);
    private static final Duration ASKED_EVERY = Duration.ofMinutes(1);
    private static final Duration INCOMPLETE_AGAIN_AFTER = Duration.ofSeconds(40);
    private static final Duration BEAT_EVERY = Duration.ofMinutes(1);
    /** ADR-011 decision 5: a job due for this long, without a sign of the worker, means that nobody works. */
    private static final Duration JOB_WAITS_TOO_LONG = Duration.ofMinutes(10);
    private static final Duration READ_COUNTS_KEPT = Duration.ofHours(2);

    private final ListingPhotoClients clients;
    private final PhotoProcessingReadiness readiness;
    private final PhotoIntakeHealthDomainRepository health;
    private final ListingPhotoReadCountDomainRepository readCounts;
    private final ListingPhotoJobDomainRepository jobs;
    /** READ COMMITTED: each guarded update sees what another instance has just committed. */
    private final TransactionTemplate transactions;

    /** The probes somebody asked for. Not under the lock: a request that failed never waits for a probe. */
    private final Set<PhotoPauseReason> asked = ConcurrentHashMap.newKeySet();
    private volatile Instant lastBeatOrNull;

    /** One probe at a time; it guards the fields below. */
    private final ReentrantLock oneAtATime = new ReentrantLock();
    private final Map<PhotoPauseReason, Instant> lastRun = new EnumMap<>(PhotoPauseReason.class);
    private final Map<PhotoPauseReason, Integer> incompleteInARow = new EnumMap<>(PhotoPauseReason.class);
    /** The pause this instance has written an ERROR line for, with the counts of the last sweep; null when none runs. */
    private PhotoPauseReason saidReasonOrNull;
    private int saidSources;
    private int saidCopies;

    public PhotoHealthProbes(ListingPhotoClients clients, PhotoProcessingReadiness readiness,
                             PhotoIntakeHealthDomainRepository health, ListingPhotoReadCountDomainRepository readCounts,
                             ListingPhotoJobDomainRepository jobs, TransactionTemplate transactions) {
        this.clients = clients;
        this.readiness = readiness;
        this.health = health;
        this.readCounts = readCounts;
        this.jobs = jobs;
        this.transactions = new TransactionTemplate(transactions.getTransactionManager());
        this.transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** A count of failures that no row holds: a sweep that closes with it ends no pause. */
    public static final long OPENS_NOTHING = -1L;

    /** What the probes of a sweep said, and the first of them that is a reason to pause. */
    public record ProbeRun(boolean allPassed, PhotoPauseReason pausedByOrNull) {
    }

    /**
     * What a sweep tells when it closes: the failures counted when it began ({@link #beginSweep}), whether every step
     * came to its end, its probes, and how many objects of the quarantine and of the media bucket should be gone by now.
     */
    public record SweepOutcome(long failureSeqAtStart, boolean finished, ProbeRun probes, int sourcesOverdue,
                               int copiesOverdue) {
    }

    /** What a sweep finds when it begins: the failures counted so far, and since when and why the intake is paused. */
    public record SweepStart(long failureSeq, Instant pausedSinceOrNull, PhotoPauseReason pauseReasonOrNull) {

        /** False when the row gave no answer, so that a pause may run that this does not name. */
        public boolean isKnown() {
            return failureSeq != OPENS_NOTHING;
        }
    }

    /** With {@link #OPENS_NOTHING} failures when it cannot be read, so that nothing opens on it. */
    public SweepStart beginSweep() {
        return inTransaction(health::read)
                .map(row -> new SweepStart(row.failureSeq(), row.intakePausedSinceOrNull(),
                        row.pauseReasonOrNull()))
                .orElse(new SweepStart(OPENS_NOTHING, null, null));
    }

    /** The probes of a sweep, one after another. A pause is written at once; its ERROR line is {@link #finishSweep}'s. */
    public ProbeRun runAll(Instant now) {
        oneAtATime.lock();
        try {
            boolean allPassed = true;
            PhotoPauseReason pausedByOrNull = null;
            for (PhotoPauseReason probe : probes()) {
                Probed probed = run(probe, now);
                allPassed &= probed.passed();
                if (pausedByOrNull == null && probed.pause() != Pause.NONE) {
                    pausedByOrNull = probe;
                }
            }
            return new ProbeRun(allPassed, pausedByOrNull);
        } finally {
            oneAtATime.unlock();
        }
    }

    /** The store, the scanner or the processor failed somebody: a failure more, and {@link #poll} asks it soon. */
    public void failed(PhotoPauseReason reason, Instant now) {
        asked.add(reason);
        write(() -> health.recordFailure(now));
    }

    /**
     * Runs the probes that were asked for, each at most once a minute, and those that gave no answer 40 seconds ago. With
     * nothing to do it asks no client, and while another probe runs it returns at once.
     */
    public void poll(Instant now) {
        if (!oneAtATime.tryLock()) {
            return;
        }
        try {
            for (PhotoPauseReason probe : probes()) {
                if (isDue(probe, now) && run(probe, now).pause() == Pause.BEGINS) {
                    say(probe, 0, 0);
                }
            }
        } finally {
            oneAtATime.unlock();
        }
    }

    /** The sign of the worker, written at most once a minute. */
    public void beat(Instant now) {
        if (lastBeatOrNull != null && now.isBefore(lastBeatOrNull.plus(BEAT_EVERY))) {
            return;
        }
        if (write(() -> health.recordBeat(now))) {
            lastBeatOrNull = now;
        }
    }

    /**
     * Closes a sweep: the one reason to pause that it found, or, when it was clean and nothing failed since it began, the
     * end of the pause. A sweep that broke off leaves the time of the last whole one, so the intake closes by itself.
     */
    public void finishSweep(SweepOutcome outcome, Instant now) {
        oneAtATime.lock();
        try {
            PhotoPauseReason reasonOrNull = reasonOrNull(outcome);
            boolean workerKnown = true;
            if (reasonOrNull == null) {
                Optional<Boolean> stale = workerStale(now);
                workerKnown = stale.isPresent();
                reasonOrNull = stale.orElse(false) ? PhotoPauseReason.WORKER_STALE : null;
            }
            if (reasonOrNull != null && pause(reasonOrNull, now) != Pause.NOT_WRITTEN) {
                say(reasonOrNull, outcome.sourcesOverdue(), outcome.copiesOverdue());
            }
            close(outcome, workerKnown && reasonOrNull == null && outcome.probes().allPassed(), now);
        } finally {
            oneAtATime.unlock();
        }
    }

    /** The reason that weighs most; the overdue objects come first because their line alone tells how many there are. */
    private PhotoPauseReason reasonOrNull(SweepOutcome outcome) {
        if (outcome.sourcesOverdue() > 0 || outcome.copiesOverdue() > 0) {
            return PhotoPauseReason.DELETION_OVERDUE;
        }
        return clients.canProcess() ? outcome.probes().pausedByOrNull() : PhotoPauseReason.PROCESSING_OFF;
    }

    /** Empty when it cannot be read: no reason to pause, and none to open either. */
    private Optional<Boolean> workerStale(Instant now) {
        return inTransaction(() -> jobs.existsDue(now.minus(JOB_WAITS_TOO_LONG)) && health.read().workerSilent(now));
    }

    private void close(SweepOutcome outcome, boolean clean, Instant now) {
        boolean opened = inTransaction(() -> {
            readCounts.purgeBefore(now.truncatedTo(ChronoUnit.HOURS).minus(READ_COUNTS_KEPT));
            return outcome.finished() && health.finishSweep(outcome.failureSeqAtStart(), clean, now);
        }).orElse(false);
        if (opened) {
            forgetPause();
            log.info("Listing takes photos again: a clean sweep ended the pause");
        }
    }

    /** While the processing is off there is no scanner and no processor to ask. */
    private List<PhotoPauseReason> probes() {
        return clients.canProcess() ? PROBES : List.of(PhotoPauseReason.STORE);
    }

    private boolean isDue(PhotoPauseReason probe, Instant now) {
        return asked.contains(probe) && elapsed(probe, ASKED_EVERY, now)
                || incompleteInARow.containsKey(probe) && elapsed(probe, INCOMPLETE_AGAIN_AFTER, now);
    }

    private boolean elapsed(PhotoPauseReason probe, Duration interval, Instant now) {
        Instant last = lastRun.get(probe);
        return last == null || !now.isBefore(last.plus(interval));
    }

    /** One probe, and what its result does to the row. Whoever asks while it runs asks for the next one. */
    private Probed run(PhotoPauseReason probe, Instant now) {
        asked.remove(probe);
        lastRun.put(probe, now);
        ProbeResult result = ask(probe, now);
        if (result == ProbeResult.PASSED) {
            incompleteInARow.remove(probe);
            write(() -> health.recordProbePassed(now));
            return new Probed(true, Pause.NONE);
        }
        log.warn("The {} probe of the listing photos did not pass ({})", probe, result);
        if (probe != PhotoPauseReason.STORE) {
            readiness.dropPass();
        }
        if (result == ProbeResult.WRONG_ANSWER) {
            incompleteInARow.remove(probe);
            return new Probed(false, pause(probe, now));
        }
        if (incompleteInARow.merge(probe, 1, Integer::sum) > 1) {
            return new Probed(false, pause(probe, now));
        }
        write(() -> health.recordFailure(now));
        return new Probed(false, Pause.NONE);
    }

    private ProbeResult ask(PhotoPauseReason probe, Instant now) {
        try {
            if (probe == PhotoPauseReason.SCANNER) {
                return clients.scanner().probe(now);
            }
            if (probe == PhotoPauseReason.PROCESSOR) {
                return clients.normalizer().probe();
            }
            clients.store().probe(Bucket.QUARANTINE);
            clients.store().probe(Bucket.MEDIA);
            return ProbeResult.PASSED;
        } catch (StoreUnavailableException e) {
            return StoreUnavailableException.WRONG_ANSWER.equals(e.code()) ? ProbeResult.WRONG_ANSWER
                    : ProbeResult.INCOMPLETE;
        } catch (RuntimeException e) {
            // a client that breaks gave no answer
            return ProbeResult.INCOMPLETE;
        }
    }

    private Pause pause(PhotoPauseReason reason, Instant now) {
        Pause pause = inTransaction(() -> health.pause(reason, now).isPresent() ? Pause.GOES_ON : Pause.BEGINS)
                .orElse(Pause.NOT_WRITTEN);
        if (pause == Pause.BEGINS) {
            // whoever ended the pause this instance has said, this one is new
            forgetPause();
        }
        return pause;
    }

    /** One ERROR line for a pause, and one more when it goes on for another reason or with more objects than before. */
    private void say(PhotoPauseReason reason, int sourcesOverdue, int copiesOverdue) {
        boolean overdue = reason == PhotoPauseReason.DELETION_OVERDUE;
        boolean said = reason == saidReasonOrNull;
        if (overdue && (!said || sourcesOverdue > saidSources || copiesOverdue > saidCopies)) {
            log.error("Listing takes no photos now: the intake is paused ({}); {} sources and {} copies could not be"
                    + " deleted in time", reason, sourcesOverdue, copiesOverdue);
        } else if (!overdue && !said) {
            log.error("Listing takes no photos now: the intake is paused ({})", reason);
        }
        saidReasonOrNull = reason;
        saidSources = sourcesOverdue;
        saidCopies = copiesOverdue;
    }

    private void forgetPause() {
        saidReasonOrNull = null;
        saidSources = 0;
        saidCopies = 0;
    }

    /** Whether the row holds it now. */
    private boolean write(Runnable statement) {
        return inTransaction(() -> {
            statement.run();
            return true;
        }).orElse(false);
    }

    /** One short transaction of its own; empty when the database did not do it, which never reaches the caller. */
    private <T> Optional<T> inTransaction(Supplier<T> work) {
        try {
            return Optional.ofNullable(transactions.execute(status -> work.get()));
        } catch (RuntimeException e) {
            log.warn("The health of the listing photos' intake could not be read or written ({})",
                    e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /** What became of a pause: none was due, the row could not be written, one ran already, or this one began it. */
    private enum Pause {
        NONE, NOT_WRITTEN, GOES_ON, BEGINS
    }

    private record Probed(boolean passed, Pause pause) {
    }
}
