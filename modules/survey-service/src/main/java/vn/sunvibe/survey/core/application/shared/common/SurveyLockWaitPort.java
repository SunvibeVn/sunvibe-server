package vn.sunvibe.survey.core.application.shared.common;

import java.time.Duration;

/** How long a survey command may take, and how long each of its waits for a lock (SV-452, SV-461). */
public interface SurveyLockWaitPort {

    /** The timeout of a command's transaction in seconds, for the transaction manager: several waits do not add up beyond it. */
    int boundSeconds();

    /**
     * {@link #boundWait()} as the first act of a command's transaction; the timeout ends with this transaction and is not
     * passed on to the next one of the same request.
     *
     * @throws IllegalStateException without an active transaction
     */
    void begin();

    /**
     * Limits every wait for a lock from here to the end of the current transaction, each on its own, and every statement
     * to the time the transaction has left now. The transaction manager rounds that time, near the end to no limit at all,
     * so a command calls this again before each lock that it may reach late.
     *
     * @throws IllegalStateException without an active transaction
     */
    void boundWait();

    /** Whether the transaction failed because a lock was not free in time; a deadlock is not that. */
    boolean isWaitEnded(RuntimeException failure);

    /**
     * Whether the transaction failed because it had no time left. A cancelled statement does not say who cancelled
     * it, so it counts only when the transaction ran for the bound.
     *
     * @param ran how long the transaction had run when it failed
     */
    boolean isBoundReached(RuntimeException failure, Duration ran);
}
