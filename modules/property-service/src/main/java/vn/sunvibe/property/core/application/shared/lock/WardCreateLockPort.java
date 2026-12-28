package vn.sunvibe.property.core.application.shared.lock;

import vn.sunvibe.property.core.domain.exception.IntakeConflictException;

import java.util.function.Supplier;

/**
 * Serializes the completions of a ward, a create or a link, so two parallel ones cannot both pass the duplicate signal
 * (property-create intake spec 5.3, E-9). A lock lives until the end of the current transaction, so both methods need an
 * active transaction and throw {@link IllegalStateException} without one.
 */
public interface WardCreateLockPort {

    /** Takes the lock of this ward without waiting. */
    boolean tryLock(String wardCode);

    /**
     * Takes the {@code users} row of the owner, as the role grant of a completion does under the lead, intake and ward locks, and
     * waits for it 3 seconds at most; the waits after it keep the limit that was in force before.
     *
     * @param lock locks the row and does nothing else that waits
     * @throws IntakeConflictException the row was not free in time; the caller's transaction has to end
     */
    <T> T withinOwnerRowWait(Supplier<T> lock);
}
