package vn.sunvibe.survey.core.infrastructure.persistence.adapter.checklist;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.SQLException;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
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

    private static PostgresChecklistSaveLockAdapter adapter(Duration wait) {
        return new PostgresChecklistSaveLockAdapter(new JdbcTemplate(), wait);
    }

    private static RuntimeException failure(String state) {
        return new CannotAcquireLockException("a row", new SQLException("reason", state));
    }
}
