package vn.sunvibe.shared.transaction;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.shared.logging.CorrelationId;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * Runs the writing part of a command in one transaction with the limits of {@link LockWaitPort} (SV-452, SV-461,
 * SV-472), so that a row which another transaction holds does not keep the caller and a connection waiting. What a
 * command does besides, such as an answer that is read later, stays outside.
 */
@Component
public class CommandTransaction {

    private static final Logger log = LoggerFactory.getLogger(CommandTransaction.class);

    private final LockWaitPort lockWaits;
    private final PlatformTransactionManager transactionManager;

    public CommandTransaction(LockWaitPort lockWaits, PlatformTransactionManager transactionManager) {
        this.lockWaits = lockWaits;
        this.transactionManager = transactionManager;
    }

    /** {@link #run(String, Isolation, Supplier)} with the isolation of the database. */
    public <T> T run(String command, Supplier<T> work) {
        return run(command, Isolation.DEFAULT, work);
    }

    /**
     * Never inside another transaction: the limits last to the end of a transaction, so they would reach the later
     * statements of the caller's.
     *
     * @param command   what the log calls it, after "A "; no value of the request
     * @param isolation for a command that relies on it, whatever the database is set to
     * @throws ChangeInProgressException when a wait or the whole transaction reached its limit before the commit
     *                                   began, so that nothing is stored; every other failure is the command's own
     */
    public <T> T run(String command, Isolation isolation, Supplier<T> work) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("A command begins its own transaction.");
        }
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.setTimeout(lockWaits.boundSeconds());
        transaction.setIsolationLevel(isolation.value());
        Progress progress = new Progress();
        try {
            return transaction.execute(status -> {
                progress.begun = System.nanoTime();
                progress.working = true;
                lockWaits.begin();
                T result = work.get();
                // The last writes wait for locks too; after them only the commit is left, whose failure proves nothing
                status.flush();
                progress.working = false;
                return result;
            });
        } catch (RuntimeException e) {
            boolean waitEnded = progress.working && lockWaits.isWaitEnded(e);
            if (!waitEnded && !(progress.working && lockWaits.isBoundReached(e, progress.ran()))) {
                throw e;
            }
            log.warn("A {} was refused: {} (correlationId={})", command, waitEnded
                    ? "a row it needs was held for too long" : "it did not end in time", CorrelationId.current());
            throw new ChangeInProgressException(e);
        }
    }

    /** Whether the transaction has begun and its commit has not. */
    private static final class Progress {

        private long begun;
        private boolean working;

        private Duration ran() {
            return Duration.ofNanos(System.nanoTime() - begun);
        }
    }
}
