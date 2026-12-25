package vn.sunvibe.survey.core.testsupport;

import org.springframework.transaction.PlatformTransactionManager;
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Duration;

/** The limits of a survey command where no row is ever held. */
public final class NoLockWaits implements LockWaitPort {

    /** Command transactions over the given manager. */
    public static CommandTransaction transaction(PlatformTransactionManager transactionManager) {
        return new CommandTransaction(new NoLockWaits(), transactionManager);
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
    public void waitToTheBound() {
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
