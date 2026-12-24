package vn.sunvibe.survey.core.application.shared.checklist;

/** How long a checklist group save waits for a lock that another transaction holds (SV-452). */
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
