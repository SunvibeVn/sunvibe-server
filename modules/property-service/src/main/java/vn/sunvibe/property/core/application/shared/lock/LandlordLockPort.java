package vn.sunvibe.property.core.application.shared.lock;

import vn.sunvibe.property.core.domain.exception.IntakeConflictException;

import java.util.function.Supplier;

/**
 * The locks of the landlord commands (property-create paper-owner spec 6.1, 7.6). A lock lives until the end of the current
 * transaction, so each method needs an active one and throws {@link IllegalStateException} without it.
 */
public interface LandlordLockPort {

    /**
     * Takes the lock of this number without waiting. Whoever writes a phone or a pending phone takes it before asking who
     * holds the number, because the two unique indexes do not see each other's column.
     *
     * @param phone +84 and 9 digits
     */
    boolean tryNumber(String phone);

    /**
     * Takes the lock of a landlord record and waits for it 3 seconds at most; the waits after it keep the limit that was in
     * force before.
     *
     * @param lock locks one record and does nothing else that waits
     * @throws IntakeConflictException the record was not free in time; the caller's transaction has to end
     */
    <T> T withinRecordWait(Supplier<T> lock);

    /** Waits for the lock that orders the attempts of one user; the transaction that holds it is short and takes no other. */
    void lockAttemptsOf(String userId);
}
