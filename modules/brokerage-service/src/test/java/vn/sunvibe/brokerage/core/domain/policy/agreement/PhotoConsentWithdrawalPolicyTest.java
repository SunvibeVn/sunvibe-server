package vn.sunvibe.brokerage.core.domain.policy.agreement;

import org.junit.jupiter.api.Test;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatus;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Who records a photo permission withdrawal, and on which agreements (brokerage-agreement BR-9, BR-16; E05-S9a spec
 * S9a-D2, PP-1): the lead's assigned Sale or a manager, on an agreement that has not ended.
 */
class PhotoConsentWithdrawalPolicyTest {

    @Test
    void mayRecord_assignedSaleOrManager_trueNeitherFalse() {
        assertTrue(PhotoConsentWithdrawalPolicy.mayRecord(true, false));
        assertTrue(PhotoConsentWithdrawalPolicy.mayRecord(false, true));
        assertTrue(PhotoConsentWithdrawalPolicy.mayRecord(true, true));
        assertFalse(PhotoConsentWithdrawalPolicy.mayRecord(false, false));
    }

    @Test
    void admits_unfinishedStatuses_onlyThose() {
        Set<AgreementStatus> admitted = EnumSet.noneOf(AgreementStatus.class);
        Arrays.stream(AgreementStatus.values()).filter(PhotoConsentWithdrawalPolicy::admits).forEach(admitted::add);

        assertEquals(EnumSet.of(AgreementStatus.DRAFTING, AgreementStatus.AWAITING_CONFIRMATION, AgreementStatus.ACTIVE,
                AgreementStatus.SUSPENDED), admitted);
        assertFalse(PhotoConsentWithdrawalPolicy.admits(AgreementStatus.EXPIRED));
        assertFalse(PhotoConsentWithdrawalPolicy.admits(AgreementStatus.TERMINATED));
        assertFalse(PhotoConsentWithdrawalPolicy.admits(AgreementStatus.CANCELLED));
    }
}
