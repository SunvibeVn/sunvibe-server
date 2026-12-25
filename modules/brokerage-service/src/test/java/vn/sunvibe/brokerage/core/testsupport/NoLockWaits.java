package vn.sunvibe.brokerage.core.testsupport;

import java.time.Duration;

import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

/** Commands over in-memory repositories: nothing holds a lock, and no failure is a wait that ended. */
public class NoLockWaits implements LockWaitPort {

    /** How often a limit was set for a later wait. */
    public int bounded;

    /** Command transactions without a resource. */
    public static CommandTransaction transaction() {
        return new CommandTransaction(new NoLockWaits(), new AbstractPlatformTransactionManager() {
            @Override
            protected Object doGetTransaction() {
                return new Object();
            }

            @Override
            protected void doBegin(Object transaction, TransactionDefinition definition) {
                // no resource
            }

            @Override
            protected void doCommit(DefaultTransactionStatus status) {
                // no resource
            }

            @Override
            protected void doRollback(DefaultTransactionStatus status) {
                // no resource
            }
        });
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
        bounded++;
    }

    @Override
    public void waitToTheBound() {
        bounded++;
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
