package vn.sunvibe.auth.core.application.shared.external.email;

/**
 * The limit on auth mail (auth-email-access spec 5.6, PD-13). A send use case enters before its transaction, so at most
 * a few requests hold a connection through SMTP, and charges right before the real send, so a throttled request costs
 * no budget. Neither call ever waits. Every refusal is logged as {@code auth.mail.refused}.
 * <p>
 * Staff notices have a share of their own (acquisition-owner-lead-queue-ui DS-D15) and three calls of their own. None of
 * them logs a refusal: a notice held back by its share is no refused mail, and the sender of the notices says it once.
 */
public interface MailSendGatePort {

    /** Takes a place among the concurrent sends. A true answer must be followed by {@link #leave()}. */
    boolean tryEnter();

    /** Takes one mail from the budget of this hour. */
    boolean tryCharge();

    /** Whether {@link #tryChargeStaff()} would say yes now. Counts nothing. */
    boolean staffShareLeft();

    /**
     * Takes a place for a staff notice, only when a second one is free, in one step. A true answer must be followed by
     * {@link #leave()}.
     */
    boolean tryEnterStaff();

    /** Takes one mail from the share of the staff notices and from the budget of this hour, or from neither. */
    boolean tryChargeStaff();

    /** Gives the place back. */
    void leave();
}
