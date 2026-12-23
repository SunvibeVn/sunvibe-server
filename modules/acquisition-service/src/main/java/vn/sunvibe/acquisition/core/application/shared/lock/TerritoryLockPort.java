package vn.sunvibe.acquisition.core.application.shared.lock;

/**
 * Serializes the changes of the person of one ward, so each change reads the person the change before it left and records
 * that person as the former one (acquisition-owner-lead-queue BR-10). The lock lives until the end of the current
 * transaction, so it needs an active transaction and throws {@link IllegalStateException} without one.
 */
public interface TerritoryLockPort {

    /** Waits until no other transaction holds the lock for this ward, then holds it. Taken before the ward is read. */
    void lockWard(String wardCode);
}
