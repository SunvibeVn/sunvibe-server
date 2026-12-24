package vn.sunvibe.survey.core.infrastructure.persistence.adapter.checklist;

import org.hibernate.TransactionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionTimedOutException;

import java.sql.SQLException;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SV-452: which failure is the end of a lock wait, and which limits there are; the wait itself needs PostgreSQL. */
class PostgresChecklistSaveLockAdapterTest {

    private final PostgresChecklistSaveLockAdapter adapter = adapter(Duration.ofSeconds(3));

    @Test
    void isWaitEnded_lockNotAvailable_anywhereAmongTheCauses() {
        assertTrue(adapter.isWaitEnded(failure("55P03")));
        assertTrue(adapter.isWaitEnded(new IllegalStateException(failure("55P03"))));
    }

    /** A deadlock, a serialization failure, a cancelled statement and a lost connection keep their own answer. */
    @ParameterizedTest
    @ValueSource(strings = {"40P01", "40001", "57014", "08006"})
    void isWaitEnded_anotherState_no(String state) {
        assertFalse(adapter.isWaitEnded(failure(state)));
    }

    @Test
    void isWaitEnded_noStateOrNoDatabaseFailure_no() {
        assertFalse(adapter.isWaitEnded(failure(null)));
        assertFalse(adapter.isWaitEnded(new CannotAcquireLockException("55P03")));
    }

    /** PostgreSQL reads 0 as no limit; three milliseconds are what "3" without a unit means. */
    @ParameterizedTest
    @ValueSource(strings = {"PT0S", "PT-1S", "PT0.003S", "PT0.099S", "PT30.001S", "PT1H"})
    void waitOutOfItsRange_isRefusedAtTheStart(String wait) {
        assertThrows(IllegalArgumentException.class, () -> adapter(Duration.parse(wait)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT0.1S", "PT30S"})
    void waitAtTheEdgeOfItsRange_isTaken(String wait) {
        assertDoesNotThrow(() -> adapter(Duration.parse(wait)));
    }

    @Test
    void boundWait_withoutATransaction_isRefused() {
        assertThrows(IllegalStateException.class, adapter::boundWait);
    }

    /** The statement is cancelled up to a second before the bound, which is rounded. */
    @Test
    void isBoundReached_cancelledStatement_onlyAfterTheBound() {
        assertTrue(adapter.isBoundReached(failure("57014"), Duration.ofSeconds(9)));
        assertFalse(adapter.isBoundReached(failure("57014"), Duration.ofMillis(8_999)));
    }

    /** Hibernate refuses the next statement, Spring the next one of its own. */
    @Test
    void isBoundReached_noTimeLeftForTheNextStatement() {
        assertTrue(adapter.isBoundReached(new IllegalStateException(new TransactionException("expired")),
                Duration.ofSeconds(10)));
        assertFalse(adapter.isBoundReached(new IllegalStateException(new TransactionException("other")),
                Duration.ofSeconds(1)));
        assertTrue(adapter.isBoundReached(new TransactionTimedOutException("expired"), Duration.ofSeconds(10)));
    }

    /** Nobody knows whether a commit that failed is stored, so it does not get the answer that nothing is. */
    @ParameterizedTest
    @ValueSource(strings = {"08006", "57014"})
    void isBoundReached_failedCommit_no(String state) {
        assertFalse(adapter.isBoundReached(new IllegalStateException(new TransactionException("commit",
                new SQLException("reason", state))), Duration.ofSeconds(11)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"40P01", "40001", "55P03", "08006"})
    void isBoundReached_anotherState_no(String state) {
        assertFalse(adapter.isBoundReached(failure(state), Duration.ofSeconds(11)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT0S", "PT0.01S", "PT2S", "PT2.999S", "PT3.5S", "PT61S"})
    void boundShorterThanALockWait_notInWholeSecondsOrTooLong_isRefusedAtTheStart(String bound) {
        assertThrows(IllegalArgumentException.class, () -> adapter(Duration.ofSeconds(3), Duration.parse(bound)));
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 60})
    void boundAtTheEdgeOfItsRange_isTaken(int seconds) {
        assertEquals(seconds, adapter(Duration.ofSeconds(3), Duration.ofSeconds(seconds)).boundSeconds());
    }

    private static PostgresChecklistSaveLockAdapter adapter(Duration wait) {
        return adapter(wait, wait.compareTo(Duration.ofSeconds(10)) <= 0 ? Duration.ofSeconds(10) : Duration.ofSeconds(60));
    }

    private static PostgresChecklistSaveLockAdapter adapter(Duration wait, Duration bound) {
        return new PostgresChecklistSaveLockAdapter(new JdbcTemplate(), wait, bound);
    }

    private static RuntimeException failure(String state) {
        return new CannotAcquireLockException("a row", new SQLException("reason", state));
    }
}
