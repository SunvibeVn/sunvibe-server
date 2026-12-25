package vn.sunvibe.shared.transaction;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.SmartTransactionObject;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SV-461, SV-472: when a command is answered that nothing was stored, and when it keeps its own failure. */
class CommandTransactionTest {

    private static final String COMMAND = "checklist start";

    private final List<String> journal = new ArrayList<>();
    private final RuntimeException failure = new IllegalStateException("the failure of the database");
    private final Transactions transactions = new Transactions();
    private final Limits limits = new Limits();
    private final CommandTransaction commands = new CommandTransaction(limits, transactions);

    @Test
    void run_limitsTheTransactionBeforeTheWork_andWritesBeforeTheCommit() {
        String result = commands.run(COMMAND, () -> {
            journal.add("work");
            return "done";
        });

        assertEquals("done", result);
        assertEquals(List.of("begin:10", "limit", "work", "flush", "commit"), journal);
    }

    /** The transaction of a command that must see what the holder of its lock committed says so itself. */
    @Test
    void run_withAnIsolation_beginsWithIt_andHasTheSameLimits() {
        limits.waitEnded = true;

        assertThrows(ChangeInProgressException.class, () -> commands.run(COMMAND, Isolation.READ_COMMITTED, this::fail));

        assertEquals(List.of("begin:10:READ_COMMITTED", "limit", "rollback"), journal);
    }

    @Test
    void run_waitEndedInTheWork_nothingIsStored_andTheCallerIsTold() {
        limits.waitEnded = true;

        ChangeInProgressException refused = assertThrows(ChangeInProgressException.class,
                () -> commands.run(COMMAND, this::fail));

        assertEquals(2, refused.getRetryAfterSeconds());
        assertEquals(List.of("begin:10", "limit", "rollback"), journal);
    }

    @Test
    void run_boundReachedInTheWork_nothingIsStored_andTheCallerIsTold() {
        limits.boundReached = true;

        assertThrows(ChangeInProgressException.class, () -> commands.run(COMMAND, this::fail));

        assertEquals(List.of("begin:10", "limit", "rollback"), journal);
        assertTrue(limits.ran.compareTo(Duration.ofSeconds(5)) < 0, "ran " + limits.ran);
    }

    /** The last writes of the work wait for locks too, and they end before the commit. */
    @Test
    void run_waitEndedWhileTheLastWritesAreSent_nothingIsStored_andTheCallerIsTold() {
        limits.waitEnded = true;
        transactions.flushFailure = failure;

        assertThrows(ChangeInProgressException.class, () -> commands.run(COMMAND, () -> "done"));

        assertEquals(List.of("begin:10", "limit", "flush", "rollback"), journal);
    }

    @Test
    void run_anotherFailureOfTheWork_isTheCallersOwn() {
        assertSame(failure, assertThrows(RuntimeException.class, () -> commands.run(COMMAND, this::fail)));
        assertEquals(List.of("begin:10", "limit", "rollback"), journal);
    }

    /** Nobody may say that nothing was stored once the commit has begun, whatever the failure looks like. */
    @Test
    void run_failureOfTheCommit_isTheCallersOwn() {
        limits.waitEnded = true;
        limits.boundReached = true;
        transactions.commitFailure = failure;

        assertSame(failure, assertThrows(RuntimeException.class, () -> commands.run(COMMAND, () -> "done")));
    }

    @Test
    void run_failureAfterTheCommit_isTheCallersOwn() {
        limits.waitEnded = true;
        limits.boundReached = true;

        assertSame(failure, assertThrows(RuntimeException.class, () -> commands.run(COMMAND, () -> {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    throw failure;
                }
            });
            return "done";
        })));
        assertTrue(journal.contains("commit"), journal.toString());
    }

    /** Without a connection there was no transaction, so its time did not run out. */
    @Test
    void run_transactionThatDidNotBegin_isTheCallersOwn() {
        limits.boundReached = true;
        transactions.beginFailure = failure;

        RuntimeException thrown = assertThrows(RuntimeException.class, () -> commands.run(COMMAND, () -> "done"));

        assertSame(failure, thrown);
    }

    /** The limits last to the end of a transaction, so they would reach the later statements of the caller's. */
    @Test
    void run_insideAnotherTransaction_isRefusedBeforeAnyLimit() {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            journal.clear();
            assertThrows(IllegalStateException.class, () -> commands.run(COMMAND, () -> {
                journal.add("work");
                return "done";
            }));
            assertEquals(List.of(), journal);
        });
    }

    private String fail() {
        throw failure;
    }

    private final class Limits implements LockWaitPort {

        private boolean waitEnded;
        private boolean boundReached;
        private Duration ran;

        @Override
        public int boundSeconds() {
            return 10;
        }

        @Override
        public void begin() {
            journal.add("limit");
        }

        @Override
        public void boundWait() {
            throw new AssertionError("The steps of the command call it.");
        }

        @Override
        public void waitToTheBound() {
            throw new AssertionError("The steps of the command call it.");
        }

        @Override
        public boolean isWaitEnded(RuntimeException e) {
            return waitEnded;
        }

        @Override
        public boolean isBoundReached(RuntimeException e, Duration ran) {
            this.ran = ran;
            return boundReached;
        }
    }

    private final class Transactions extends AbstractPlatformTransactionManager {

        private RuntimeException beginFailure;
        private RuntimeException flushFailure;
        private RuntimeException commitFailure;

        @Override
        protected Object doGetTransaction() {
            return new SmartTransactionObject() {
                @Override
                public boolean isRollbackOnly() {
                    return false;
                }

                @Override
                public void flush() {
                    journal.add("flush");
                    throwIfAny(flushFailure);
                }
            };
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            throwIfAny(beginFailure);
            journal.add("begin:" + definition.getTimeout()
                    + (definition.getIsolationLevel() == TransactionDefinition.ISOLATION_READ_COMMITTED
                            ? ":READ_COMMITTED" : ""));
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            throwIfAny(commitFailure);
            journal.add("commit");
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            journal.add("rollback");
        }

        private static void throwIfAny(RuntimeException failure) {
            if (failure != null) {
                throw failure;
            }
        }
    }
}
