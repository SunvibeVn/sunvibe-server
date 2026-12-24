package vn.sunvibe.survey.core.application.shared.checklist;

import java.time.Duration;

/** How long a checklist group save may take, and how long each of its waits for a lock (SV-452). */
public interface ChecklistSaveLockPort {

    /** The timeout of a save's transaction in seconds, for the transaction manager: several waits do not add up beyond it. */
    int boundSeconds();

    /**
     * Limits every wait for a lock from here to the end of the current transaction, each on its own, and every statement
     * to the time the transaction has left now. The transaction manager counts that time in whole seconds, and near the end
     * as none at all, so this is called again before a statement that locks many rows.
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
