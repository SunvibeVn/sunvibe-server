package vn.sunvibe.brokerage.core.domain.policy.agreement;

import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatus;

/**
 * Who records a photo permission withdrawal and on which agreements (brokerage-agreement BR-9, BR-16, US-7 AC-1; E05-S9b
 * spec S9b-D5): one pure rule for the detail's hint and for the command, so the two cannot drift. The two columns are
 * separate, as the stops' are, so the command answers its permission and its state refusals in their own steps.
 */
public final class PhotoConsentWithdrawalPolicy {

    private PhotoConsentWithdrawalPolicy() {
    }

    /**
     * The viewer column, on the basis lead read now: the assignee or a manager, as for the owner's withdrawal.
     *
     * @param viewerIsAssignedSale the lead's current assignee holding SALE or SALE_LEADER
     * @param viewerIsManager      a viewer holding SALE_LEADER, SALES_MANAGER or ADMIN
     */
    public static boolean mayRecord(boolean viewerIsAssignedSale, boolean viewerIsManager) {
        return viewerIsAssignedSale || viewerIsManager;
    }

    /** The state column, on the agreement's effective state: every agreement that has not ended. */
    public static boolean admits(AgreementStatus status) {
        return status.isUnfinished();
    }
}
