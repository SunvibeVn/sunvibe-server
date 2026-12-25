package vn.sunvibe.survey.core.testsupport;

import org.springframework.transaction.PlatformTransactionManager;
import vn.sunvibe.survey.core.application.shared.common.SurveyCommandTransaction;
import vn.sunvibe.survey.core.application.shared.common.SurveyLockWaitPort;

import java.time.Duration;

/** The limits of a survey command where no row is ever held. */
public final class NoLockWaits implements SurveyLockWaitPort {

    /** Command transactions over the given manager. */
    public static SurveyCommandTransaction transaction(PlatformTransactionManager transactionManager) {
        return new SurveyCommandTransaction(new NoLockWaits(), transactionManager);
    }

    @Override
    public int boundSeconds() {
        return 10;
    }

    @Override
    public void begin() {
        // nothing waits
    }

    @Override
    public void boundWait() {
        // nothing waits
    }

    @Override
    public boolean isWaitEnded(RuntimeException failure) {
        return false;
    }

    @Override
    public boolean isBoundReached(RuntimeException failure, Duration ran) {
        return false;
    }
}
