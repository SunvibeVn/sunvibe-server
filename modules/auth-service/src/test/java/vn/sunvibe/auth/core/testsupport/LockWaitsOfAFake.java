package vn.sunvibe.auth.core.testsupport;

import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.TransactionTimedOutException;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Duration;

/** Commands over in-memory repositories: a wait has ended when a fake throws {@link CannotAcquireLockException}. */
public class LockWaitsOfAFake implements LockWaitPort {

    /** The time of the transaction is over when the next limit is set. */
    public boolean timeOver;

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
        if (timeOver) {
            throw new TransactionTimedOutException("the time of the transaction is over");
        }
    }

    @Override
    public void waitToTheBound() {
        // nothing waits
    }

    @Override
    public boolean isWaitEnded(RuntimeException failure) {
        return failure instanceof CannotAcquireLockException;
    }

    @Override
    public boolean isBoundReached(RuntimeException failure, Duration ran) {
        return failure instanceof TransactionTimedOutException;
    }
}
