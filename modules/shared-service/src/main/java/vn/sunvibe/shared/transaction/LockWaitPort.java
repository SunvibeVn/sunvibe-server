package vn.sunvibe.shared.transaction;

import java.time.Duration;

/** How long a command may take, and how long each of its waits for a lock (SV-452, SV-461). */
public interface LockWaitPort {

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
     * to the time the transaction has left now. The transaction manager counts in whole seconds and not to the end, so a
     * command calls this again before each lock that it may reach late.
     *
     * @throws IllegalStateException without an active transaction
     */
    void boundWait();

    /**
     * For a command that must not give way to others and takes a single lock: from here on a wait for a lock lasts until
     * the time of the transaction is over, and no longer. It goes before that lock.
     *
     * @throws IllegalStateException without an active transaction
     */
    default void waitToTheBound() {
        boundWait();
    }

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
