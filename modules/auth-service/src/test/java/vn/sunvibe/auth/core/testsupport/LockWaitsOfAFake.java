package vn.sunvibe.auth.core.testsupport;

import org.springframework.dao.CannotAcquireLockException;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Duration;

/** Commands over in-memory repositories: a wait has ended when a fake throws {@link CannotAcquireLockException}. */
public class LockWaitsOfAFake implements LockWaitPort {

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
        return failure instanceof CannotAcquireLockException;
    }

    @Override
    public boolean isBoundReached(RuntimeException failure, Duration ran) {
        return false;
    }
}
