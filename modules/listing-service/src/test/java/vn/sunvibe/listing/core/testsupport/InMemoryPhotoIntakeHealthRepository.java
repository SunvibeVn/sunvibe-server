package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.domain.model.photo.PhotoIntakeHealth;
import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;
import vn.sunvibe.listing.core.domain.repository.PhotoIntakeHealthDomainRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * The health row of the photo intake in memory, with the conditions of the adapter's statements. The intake is open, at
 * any time a test uses, unless the test closes it. Each call goes into the given list as {@code health.<call>}, and says
 * so when a transaction was open, as {@link InMemoryMediaStore} records the store's; {@link #onCall} sees it first and may
 * fail it.
 */
public final class InMemoryPhotoIntakeHealthRepository implements PhotoIntakeHealthDomainRepository {

    /** Later than every time of a test, so the last sweep is never too old. */
    private static final Instant ALWAYS_FRESH = Instant.parse("2999-01-01T00:00:00Z");

    private final List<String> calls;
    private PhotoIntakeHealth row = new PhotoIntakeHealth(0, null, ALWAYS_FRESH, null, null, null, null);
    /** Runs at the start of every call with its text; what it throws is the call's failure. */
    public Consumer<String> onCall = call -> { };

    public InMemoryPhotoIntakeHealthRepository() {
        this(new ArrayList<>());
    }

    public InMemoryPhotoIntakeHealthRepository(List<String> calls) {
        this.calls = calls;
    }

    /** The row as it is, without recording a call. */
    public PhotoIntakeHealth row() {
        return row;
    }

    /** Sets the row as if earlier calls had left it so, without recording one. */
    public void put(PhotoIntakeHealth health) {
        row = health;
    }

    /** A pause without anything else changed, as another instance would have written it before. */
    public void paused(PhotoPauseReason reason, Instant since) {
        row = new PhotoIntakeHealth(row.failureSeq(), row.lastFailureAtOrNull(), row.lastSweepOkAtOrNull(),
                row.lastProbeOkAtOrNull(), row.lastWorkerBeatAtOrNull(), since, reason);
    }

    public List<String> calls() {
        return List.copyOf(calls);
    }

    @Override
    public PhotoIntakeHealth read() {
        call("read");
        return row;
    }

    @Override
    public void recordFailure(Instant now) {
        call("recordFailure");
        row = new PhotoIntakeHealth(row.failureSeq() + 1, now, row.lastSweepOkAtOrNull(), row.lastProbeOkAtOrNull(),
                row.lastWorkerBeatAtOrNull(), row.intakePausedSinceOrNull(), row.pauseReasonOrNull());
    }

    @Override
    public Optional<PhotoPauseReason> pause(PhotoPauseReason reason, Instant now) {
        call("pause " + reason);
        Optional<PhotoPauseReason> before = Optional.ofNullable(row.pauseReasonOrNull());
        row = new PhotoIntakeHealth(row.failureSeq() + 1, now, row.lastSweepOkAtOrNull(), row.lastProbeOkAtOrNull(),
                row.lastWorkerBeatAtOrNull(), before.isPresent() ? row.intakePausedSinceOrNull() : now, reason);
        return before;
    }

    @Override
    public void recordProbePassed(Instant now) {
        call("recordProbePassed");
        row = new PhotoIntakeHealth(row.failureSeq(), row.lastFailureAtOrNull(), row.lastSweepOkAtOrNull(), now,
                row.lastWorkerBeatAtOrNull(), row.intakePausedSinceOrNull(), row.pauseReasonOrNull());
    }

    @Override
    public void recordBeat(Instant now) {
        call("recordBeat");
        row = new PhotoIntakeHealth(row.failureSeq(), row.lastFailureAtOrNull(), row.lastSweepOkAtOrNull(),
                row.lastProbeOkAtOrNull(), now, row.intakePausedSinceOrNull(), row.pauseReasonOrNull());
    }

    @Override
    public boolean finishSweep(long failureSeqAtStart, boolean clean, Instant now) {
        call("finishSweep");
        boolean opens = clean && row.failureSeq() == failureSeqAtStart;
        boolean lifted = opens && row.intakePausedSinceOrNull() != null;
        row = new PhotoIntakeHealth(row.failureSeq(), row.lastFailureAtOrNull(), now, row.lastProbeOkAtOrNull(),
                row.lastWorkerBeatAtOrNull(), opens ? null : row.intakePausedSinceOrNull(),
                opens ? null : row.pauseReasonOrNull());
        return lifted;
    }

    private void call(String text) {
        InMemoryMediaStore.record("health." + text, calls, onCall);
    }
}
