package vn.sunvibe.property.core.application.service.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.testsupport.NoLockWaits;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the clean-up refuses to start with; what it does is in the PostgreSQL test of the app. */
class LandlordPartyCleanupServiceTest {

    private static LandlordPartyCleanupService keeping(int days) {
        return new LandlordPartyCleanupService(null, null, new NoLockWaits(), null, null, null, null, null, null, null, null, days,
                2000, Duration.ofSeconds(15));
    }

    /** 0 would erase what somebody typed a moment ago. */
    @Test
    void keepDays_belowOne_failsStart() {
        for (int days : new int[] {0, -1}) {
            String message = assertThrows(IllegalArgumentException.class, () -> keeping(days)).getMessage();
            assertTrue(message.contains("app.property.intake.landlord-cleanup.keep-days"), message);
        }
        assertDoesNotThrow(() -> keeping(1));
    }
}
