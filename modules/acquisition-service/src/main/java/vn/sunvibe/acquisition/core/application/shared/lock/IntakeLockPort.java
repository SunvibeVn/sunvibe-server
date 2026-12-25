package vn.sunvibe.acquisition.core.application.shared.lock;

/**
 * Serializes concurrent intake submissions so that two requests with the same idempotency key, or the same phone,
 * cannot both pass the duplicate checks (acquisition-owner-intake BR-10), and two sendings of one lead note so that
 * only the first is saved (SV-245). A lock lives until the end of the current transaction, so every method needs an
 * active transaction and throws {@link IllegalStateException} without one. A wait lasts as long as the command may wait.
 */
public interface IntakeLockPort {

    /** Waits until no other transaction holds the lock for this idempotency key, then holds it. */
    void lockIdempotencyKey(String key);

    /** Waits until no other transaction holds the lock for this normalized phone, then holds it. */
    void lockPhone(String phoneNormalized);

    /**
     * Waits until no other transaction holds the lock for this note key of this user, then holds it.
     *
     * @throws org.springframework.dao.PessimisticLockingFailureException the lock was not free within 3 seconds; the
     *         transaction can only be rolled back
     */
    void lockNoteKey(String userId, String key);
}
