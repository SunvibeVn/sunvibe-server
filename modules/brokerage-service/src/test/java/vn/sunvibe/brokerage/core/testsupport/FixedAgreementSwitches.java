package vn.sunvibe.brokerage.core.testsupport;

import vn.sunvibe.brokerage.core.application.shared.AgreementSwitches;

/**
 * The agreement switches fixed at construction: sending to owners, the landlord's online answers and the fee-name check
 * on, unless built with {@link #off()} (sending off), {@link #onlineAnswersOff()} (online answers off) or
 * {@link #feeNameCheckOff()} (the check off).
 */
public final class FixedAgreementSwitches implements AgreementSwitches {

    private final boolean ownerSendingEnabled;
    private final boolean ownerOnlineAnswersEnabled;
    private final boolean feeNameCheckEnabled;

    public FixedAgreementSwitches() {
        this(true, true, true);
    }

    private FixedAgreementSwitches(boolean ownerSendingEnabled, boolean ownerOnlineAnswersEnabled,
                                   boolean feeNameCheckEnabled) {
        this.ownerSendingEnabled = ownerSendingEnabled;
        this.ownerOnlineAnswersEnabled = ownerOnlineAnswersEnabled;
        this.feeNameCheckEnabled = feeNameCheckEnabled;
    }

    /** Sending to owners off; the landlord's online answers on. */
    public static FixedAgreementSwitches off() {
        return new FixedAgreementSwitches(false, true, true);
    }

    /** The landlord's online answers off (as in every deployed environment); sending to owners on. */
    public static FixedAgreementSwitches onlineAnswersOff() {
        return new FixedAgreementSwitches(true, false, true);
    }

    /** The fee-name check off (as in the dev profile alone); sending to owners and the online answers on. */
    public static FixedAgreementSwitches feeNameCheckOff() {
        return new FixedAgreementSwitches(true, true, false);
    }

    @Override
    public boolean ownerSendingEnabled() {
        return ownerSendingEnabled;
    }

    @Override
    public boolean ownerOnlineAnswersEnabled() {
        return ownerOnlineAnswersEnabled;
    }

    @Override
    public boolean feeNameCheckEnabled() {
        return feeNameCheckEnabled;
    }
}
