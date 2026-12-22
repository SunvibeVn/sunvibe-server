package vn.sunvibe.survey.core.testsupport;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import vn.sunvibe.survey.core.domain.model.media.IntakeHealth;
import vn.sunvibe.survey.core.domain.model.media.PauseReason;
import vn.sunvibe.survey.core.domain.repository.media.IntakeHealthRepository;

/**
 * The intake health row in memory (survey-media spec A-18); every call is recorded. The media scheduler's threads write
 * it while a test reads it (SV-378), so a read of {@link #calls} sees one state of the list and each write is one step.
 */
public class InMemoryIntakeHealth implements IntakeHealthRepository {

    public volatile IntakeHealth row;
    public final List<String> calls = new CopyOnWriteArrayList<>();

    /** Open: no pause, a complete sweep at {@code now}. */
    public synchronized InMemoryIntakeHealth open(Instant now) {
        row = new IntakeHealth(0, 1, now, now, null, null, null, null, null, null);
        return this;
    }

    /** Paused for the reason since {@code now}. */
    public synchronized void pause(PauseReason reason, Instant now) {
        row = new IntakeHealth(1, 2, now, now, now, null, null, null, now, reason);
    }

    /** Open, but the last complete sweep at {@code lastSweep}. */
    public synchronized void sweptAt(Instant lastSweep) {
        row = new IntakeHealth(0, 1, lastSweep, lastSweep, null, null, null, null, null, null);
    }

    /** Runs once a resume took effect, before its caller goes on. */
    public Runnable afterResume = () -> { };

    @Override
    public synchronized IntakeHealth read() {
        calls.add("read");
        return row;
    }

    /** spec A-18: one more failure; a pause keeps the first pause time and reason. */
    @Override
    public synchronized void recordFailure(PauseReason reason, boolean pause, Instant appNow) {
        calls.add("failure:" + reason + (pause ? ":pause" : ""));
        if (row == null) {
            return;
        }
        boolean opening = pause && row.intakePausedSince() == null;
        row = new IntakeHealth(row.failureSeq() + 1, row.stateEpoch() + (opening ? 1 : 0), row.lastSweepOkAt(),
                row.lastProbeOkAt(), appNow, row.lastWorkerBeatAt(), row.lastDeletionBeatAt(), row.scanBlockedSince(),
                pause && row.intakePausedSince() == null ? appNow : row.intakePausedSince(),
                pause && row.pauseReason() == null ? reason : row.pauseReason());
    }

    @Override
    public synchronized void setScanBlocked(Instant appNow) {
        calls.add("scanBlocked");
        if (row != null && row.scanBlockedSince() == null) {
            row = new IntakeHealth(row.failureSeq(), row.stateEpoch(), row.lastSweepOkAt(), row.lastProbeOkAt(),
                    row.lastFailureAt(), row.lastWorkerBeatAt(), row.lastDeletionBeatAt(), appNow,
                    row.intakePausedSince(), row.pauseReason());
        }
    }

    @Override
    public synchronized void recordProbePassed(boolean clearScanBlock, Instant appNow) {
        calls.add(clearScanBlock ? "probePassed:scanUnblocked" : "probePassed");
        if (row != null) {
            row = new IntakeHealth(row.failureSeq(), row.stateEpoch(), row.lastSweepOkAt(), appNow,
                    row.lastFailureAt(), row.lastWorkerBeatAt(), row.lastDeletionBeatAt(),
                    clearScanBlock ? null : row.scanBlockedSince(),
                    row.intakePausedSince(), row.pauseReason());
        }
    }

    /** spec A-18: only while paused and with the sequence read before the sweep's probes. */
    @Override
    public synchronized boolean resumeIf(long seqAtStart, Instant appNow) {
        calls.add("resume");
        if (row == null || row.failureSeq() != seqAtStart || row.intakePausedSince() == null) {
            return false;
        }
        row = new IntakeHealth(row.failureSeq(), row.stateEpoch() + 1, appNow, row.lastProbeOkAt(),
                row.lastFailureAt(), row.lastWorkerBeatAt(), row.lastDeletionBeatAt(), row.scanBlockedSince(), null,
                null);
        calls.add("resumed");
        afterResume.run();
        return true;
    }

    @Override
    public synchronized void recordSweepCompleted(Instant appNow) {
        calls.add("swept");
        if (row != null) {
            row = new IntakeHealth(row.failureSeq(), row.stateEpoch(), appNow, row.lastProbeOkAt(),
                    row.lastFailureAt(), row.lastWorkerBeatAt(), row.lastDeletionBeatAt(), row.scanBlockedSince(),
                    row.intakePausedSince(), row.pauseReason());
        }
    }

    @Override
    public synchronized void beatWorker(Instant appNow) {
        calls.add("workerBeat");
        if (row != null) {
            row = new IntakeHealth(row.failureSeq(), row.stateEpoch(), row.lastSweepOkAt(), row.lastProbeOkAt(),
                    row.lastFailureAt(), appNow, row.lastDeletionBeatAt(), row.scanBlockedSince(),
                    row.intakePausedSince(), row.pauseReason());
        }
    }

    @Override
    public synchronized void beatDeletion(Instant appNow) {
        calls.add("deletionBeat");
        if (row != null) {
            row = new IntakeHealth(row.failureSeq(), row.stateEpoch(), row.lastSweepOkAt(), row.lastProbeOkAt(),
                    row.lastFailureAt(), row.lastWorkerBeatAt(), appNow, row.scanBlockedSince(),
                    row.intakePausedSince(), row.pauseReason());
        }
    }
}
