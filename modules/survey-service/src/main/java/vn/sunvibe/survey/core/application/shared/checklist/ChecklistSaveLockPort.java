package vn.sunvibe.survey.core.application.shared.checklist;

import java.time.Duration;

/** How long a checklist group save may take, and how long each of its waits for a lock (SV-452). */
public interface ChecklistSaveLockPort {

    /**
     * The timeout of a save's transaction in seconds, for the transaction manager: it gives each statement the time that
     * is left, so that many short waits, also those of one statement, do not add up beyond it.
     */
    int boundSeconds();

    /**
     * Limits every wait for a lock from here to the end of the current transaction, each on its own.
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
