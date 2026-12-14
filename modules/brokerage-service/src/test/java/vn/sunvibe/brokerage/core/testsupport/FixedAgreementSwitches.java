package vn.sunvibe.brokerage.core.testsupport;

import vn.sunvibe.brokerage.core.application.shared.AgreementSwitches;

/**
 * The agreement switches fixed at construction: sending to owners and the landlord's online answers on, unless built
 * with {@link #off()} (sending off) or {@link #onlineAnswersOff()} (online answers off).
 */
public final class FixedAgreementSwitches implements AgreementSwitches {

    private final boolean ownerSendingEnabled;
    private final boolean ownerOnlineAnswersEnabled;

    public FixedAgreementSwitches() {
        this(true, true);
    }

    private FixedAgreementSwitches(boolean ownerSendingEnabled, boolean ownerOnlineAnswersEnabled) {
        this.ownerSendingEnabled = ownerSendingEnabled;
        this.ownerOnlineAnswersEnabled = ownerOnlineAnswersEnabled;
    }

    /** Sending to owners off; the landlord's online answers on. */
    public static FixedAgreementSwitches off() {
        return new FixedAgreementSwitches(false, true);
    }

    /** The landlord's online answers off (as in every deployed environment); sending to owners on. */
    public static FixedAgreementSwitches onlineAnswersOff() {
        return new FixedAgreementSwitches(true, false);
    }

    @Override
    public boolean ownerSendingEnabled() {
        return ownerSendingEnabled;
    }

    @Override
    public boolean ownerOnlineAnswersEnabled() {
        return ownerOnlineAnswersEnabled;
    }
}
