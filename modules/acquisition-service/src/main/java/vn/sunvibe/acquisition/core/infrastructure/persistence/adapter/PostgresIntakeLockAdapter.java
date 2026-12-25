package vn.sunvibe.acquisition.core.infrastructure.persistence.adapter;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.sunvibe.acquisition.core.application.shared.lock.IntakeLockPort;

import java.sql.SQLException;

/**
 * PostgreSQL implementation of {@link IntakeLockPort}: transaction-level advisory locks on a hash of the text, so
 * the lock is released by the commit or rollback of the caller. Requires an active transaction: without one the
 * database would release the lock at once and protect nothing, so it is refused with an exception.
 */
@Component
@RequiredArgsConstructor
public class PostgresIntakeLockAdapter implements IntakeLockPort {

    private static final String LOCK_SQL = "select pg_advisory_xact_lock(hashtext(?))";
    /** Keeps the note keys apart from the locks above, which a public request can take ("NOTE"). */
    private static final int NOTE_NAMESPACE = 0x4E4F5445;
    private static final String NOTE_LOCK_SQL = "select pg_advisory_xact_lock(?, hashtext(?))";
    private static final String LIMIT_SQL = "select current_setting('lock_timeout')";
    private static final String SET_LIMIT_SQL = "select set_config('lock_timeout', ?, true)";
    private static final String LIMIT = "3s";
    /** SQLSTATE lock_not_available; Spring has no exception of its own for it. */
    private static final String LOCK_NOT_AVAILABLE = "55P03";

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void lockIdempotencyKey(String key) {
        lock("idem:" + key);
    }

    @Override
    public void lockPhone(String phoneNormalized) {
        lock("phone:" + phoneNormalized);
    }

    @Override
    public void lockNoteKey(String userId, String key) {
        requireTransaction();
        // Bounded: a waiting request holds a database connection, and clients send a note again when it takes long
        String limitBefore = jdbcTemplate.queryForObject(LIMIT_SQL, String.class);
        jdbcTemplate.queryForObject(SET_LIMIT_SQL, String.class, LIMIT);
        try {
            jdbcTemplate.query(NOTE_LOCK_SQL, (RowCallbackHandler) resultSet -> { }, NOTE_NAMESPACE,
                    userId + ":" + key);
        } catch (DataAccessException e) {
            if (e.getMostSpecificCause() instanceof SQLException cause
                    && LOCK_NOT_AVAILABLE.equals(cause.getSQLState())) {
                throw new CannotAcquireLockException("A note key was not free in time.", e);
            }
            throw e;
        }
        // The waits after this one, for the lead's row, keep the limit of the command
        jdbcTemplate.queryForObject(SET_LIMIT_SQL, String.class, limitBefore);
    }

    private void lock(String text) {
        requireTransaction();
        // The function returns void, so there is no value to read
        jdbcTemplate.query(LOCK_SQL, (RowCallbackHandler) resultSet -> { }, text);
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("An intake lock needs an active transaction.");
        }
    }
}
