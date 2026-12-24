package vn.sunvibe.survey.core.application.shared.checklist;

/**
 * How long a checklist group save waits for a row that another transaction holds (SV-452). Of the commands that lock
 * these rows only the saves have the limit: clients send them again by themselves, so without one each waiting save holds
 * a connection and one of its user's places, and more of them join.
 */
public interface ChecklistSaveLockPort {

    /**
     * Limits every wait for a lock from here to the end of the current transaction, each on its own.
     *
     * @throws IllegalStateException without an active transaction
     */
    void boundWait();

    /** Whether the transaction failed because a lock was not free in time; a deadlock is not that. */
    boolean isWaitEnded(RuntimeException failure);
}
