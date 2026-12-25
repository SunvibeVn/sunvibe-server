package vn.sunvibe.property.core.application.shared.lock;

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
     * Bounds what the rest of the transaction waits for a row lock to 3 seconds. Called directly before a landlord record is
     * locked, never earlier, where it would also cap the wait for the lead.
     */
    void boundRecordWait();

    /** Waits for the lock that orders the attempts of one user; the transaction that holds it is short and takes no other. */
    void lockAttemptsOf(String userId);
}
