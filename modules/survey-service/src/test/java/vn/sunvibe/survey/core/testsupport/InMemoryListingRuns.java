package vn.sunvibe.survey.core.testsupport;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import vn.sunvibe.survey.core.domain.model.media.ListingRun;
import vn.sunvibe.survey.core.domain.repository.media.SurveyMediaListingRunDomainRepository;

/** One full-listing run in memory (survey-media spec 4.4 step 4), with the fencing and the resume rule of A-18. */
public final class InMemoryListingRuns implements SurveyMediaListingRunDomainRepository {

    /** The latest run; null before the first. */
    public ListingRun run;
    /** Another runner takes the lease when this many progress writes have passed; never while negative. */
    public int progressBeforeLeaseLost = -1;

    @Override
    public Optional<ListingRun> leaseOpen(String token, Instant leaseUntil, Instant now) {
        if (run == null || run.finishedAtOrNull() != null
                || (run.leaseUntilOrNull() != null && !run.leaseUntilOrNull().isBefore(now))) {
            return Optional.empty();
        }
        run = new ListingRun(run.id(), run.startedAt(), token, leaseUntil, run.startAfterKeyOrNull(), run.keysSeen(),
                run.undeletedCount(), null);
        return Optional.of(run);
    }

    @Override
    public Optional<ListingRun> startIfDue(String token, Instant leaseUntil, Instant dueBefore, Instant now) {
        if (run != null && (run.finishedAtOrNull() == null || run.startedAt().isAfter(dueBefore))) {
            return Optional.empty();
        }
        run = new ListingRun(run == null ? 1 : run.id() + 1, now, token, leaseUntil, null, 0, 0, null);
        return Optional.of(run);
    }

    @Override
    public boolean progress(long id, String token, String startAfterKey, int keysSeen, int undeleted,
                            Instant leaseUntil) {
        if (progressBeforeLeaseLost >= 0 && progressBeforeLeaseLost-- == 0) {
            run = new ListingRun(run.id(), run.startedAt(), "ANOTHER", leaseUntil, run.startAfterKeyOrNull(),
                    run.keysSeen(), run.undeletedCount(), null);
        }
        if (!holds(id, token)) {
            return false;
        }
        run = new ListingRun(id, run.startedAt(), token, leaseUntil, startAfterKey, run.keysSeen() + keysSeen,
                run.undeletedCount() + undeleted, null);
        return true;
    }

    @Override
    public boolean finish(long id, String token, Instant now) {
        if (!holds(id, token)) {
            return false;
        }
        run = new ListingRun(id, run.startedAt(), null, null, null, run.keysSeen(), run.undeletedCount(), now);
        return true;
    }

    @Override
    public List<Long> abandonStartedBefore(Instant cutoff, Instant now) {
        return List.of();
    }

    @Override
    public boolean blocksResume() {
        return run != null && run.undeletedCount() > 0
                && (run.finishedAtOrNull() == null || run.startAfterKeyOrNull() == null);
    }

    private boolean holds(long id, String token) {
        return run != null && run.id() == id && run.finishedAtOrNull() == null
                && token.equals(run.leaseTokenOrNull());
    }
}
