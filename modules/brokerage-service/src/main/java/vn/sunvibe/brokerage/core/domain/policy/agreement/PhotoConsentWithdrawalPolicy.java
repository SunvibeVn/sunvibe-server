package vn.sunvibe.brokerage.core.domain.policy.agreement;

import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatus;

/**
 * Who records an owner's photo permission withdrawal, and on which agreements (brokerage-agreement BR-9, BR-16; E05-S9a
 * spec S9a-D2).
 */
public final class PhotoConsentWithdrawalPolicy {

    private PhotoConsentWithdrawalPolicy() {
    }

    /** brokerage-agreement BR-16: the lead's assigned Sale or a manager records it. */
    public static boolean mayRecord(boolean viewerIsAssignedSale, boolean viewerIsManager) {
        return viewerIsAssignedSale || viewerIsManager;
    }

    /** brokerage-agreement BR-9: a withdrawal is recorded on an agreement that has not ended. */
    public static boolean admits(AgreementStatus status) {
        return status.isUnfinished();
    }
}
