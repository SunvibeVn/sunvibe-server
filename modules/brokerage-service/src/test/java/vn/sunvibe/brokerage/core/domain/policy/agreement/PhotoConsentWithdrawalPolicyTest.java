package vn.sunvibe.brokerage.core.domain.policy.agreement;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatus;

import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Who records a photo permission withdrawal and on which agreements (brokerage-agreement BR-16, US-7 AC-1; E05-S9b spec
 * S9b-D5, PP-1).
 */
class PhotoConsentWithdrawalPolicyTest {

    private static final Set<AgreementStatus> UNFINISHED = EnumSet.of(AgreementStatus.DRAFTING,
            AgreementStatus.AWAITING_CONFIRMATION, AgreementStatus.ACTIVE, AgreementStatus.SUSPENDED);

    @Test
    void mayRecord_assigneeOrManager_only() {
        assertTrue(PhotoConsentWithdrawalPolicy.mayRecord(true, false));
        assertTrue(PhotoConsentWithdrawalPolicy.mayRecord(false, true));
        assertTrue(PhotoConsentWithdrawalPolicy.mayRecord(true, true));
        assertFalse(PhotoConsentWithdrawalPolicy.mayRecord(false, false));
    }

    @ParameterizedTest
    @EnumSource(AgreementStatus.class)
    void admits_eachStatus_unfinishedOnly(AgreementStatus status) {
        assertEquals(UNFINISHED.contains(status), PhotoConsentWithdrawalPolicy.admits(status));
    }
}
