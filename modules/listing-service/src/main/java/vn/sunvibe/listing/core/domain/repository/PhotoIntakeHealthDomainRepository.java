package vn.sunvibe.listing.core.domain.repository;

import vn.sunvibe.listing.core.domain.model.photo.PhotoIntakeHealth;
import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;

import java.time.Instant;
import java.util.Optional;

/**
 * Domain Repository Interface - the health row of the photo intake (listing-publish E06-S13 spec 5.5). Every write is one
 * statement on that row, called in a short transaction that holds no other lock. The times are the application's.
 */
public interface PhotoIntakeHealthDomainRepository {

    /** The row as committed, without a lock. */
    PhotoIntakeHealth read();

    /** One failure more, and its time; a pause does not begin or end. */
    void recordFailure(Instant now);

    /**
     * Pauses the intake for this reason, which counts as a failure too. A pause that runs already keeps its start and
     * gets the newer reason.
     *
     * @return the reason it was paused for before; empty when it was open
     */
    Optional<PhotoPauseReason> pause(PhotoPauseReason reason, Instant now);

    /** A probe passed: its time, for whoever reads the row in an incident. No pause ends by it. */
    void recordProbePassed(Instant now);

    /** The sign of the worker that checks the photos. */
    void recordBeat(Instant now);

    /**
     * A sweep that did all its steps: its time, and the end of the pause when it was clean and no failure was counted
     * since {@code failureSeqAtStart}; one guarded statement.
     *
     * @return true when this call ended a pause
     */
    boolean finishSweep(long failureSeqAtStart, boolean clean, Instant now);
}
