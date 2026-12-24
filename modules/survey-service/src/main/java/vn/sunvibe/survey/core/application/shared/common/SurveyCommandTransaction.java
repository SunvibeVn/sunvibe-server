package vn.sunvibe.survey.core.application.shared.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.shared.logging.CorrelationId;
import vn.sunvibe.survey.core.application.exception.common.SurveyChangeInProgressException;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * Runs the writing part of a survey command in one transaction with the limits of {@link SurveyLockWaitPort} (SV-452,
 * SV-461), so that a row which another transaction holds does not keep the caller and a connection waiting. What a
 * command does besides, such as an answer that is read later, stays outside.
 */
@Component
public class SurveyCommandTransaction {

    private static final Logger log = LoggerFactory.getLogger(SurveyCommandTransaction.class);

    private final SurveyLockWaitPort lockWaits;
    private final TransactionTemplate transaction;

    public SurveyCommandTransaction(SurveyLockWaitPort lockWaits, PlatformTransactionManager transactionManager) {
        this.lockWaits = lockWaits;
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setTimeout(lockWaits.boundSeconds());
    }

    /**
     * Never inside another transaction: the limits last to the end of a transaction, so they would reach the later
     * statements of the caller's.
     *
     * @param command what the log calls it, after "A "; no value of the request
     * @throws SurveyChangeInProgressException when a wait or the whole transaction reached its limit before the commit
     *                                         began, so that nothing is stored; every other failure is the command's own
     */
    public <T> T run(String command, Supplier<T> work) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("A survey command begins its own transaction.");
        }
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
            throw new SurveyChangeInProgressException(e);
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
