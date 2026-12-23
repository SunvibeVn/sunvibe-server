package vn.sunvibe.acquisition.core.infrastructure.persistence.adapter;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.sunvibe.acquisition.core.application.shared.lock.TerritoryLockPort;

/**
 * PostgreSQL implementation of {@link TerritoryLockPort}: a transaction-level advisory lock on the ward code, because a
 * ward nobody holds has no row to lock. The two-number form of the lock has its own key space, so no key of
 * {@link PostgresIntakeLockAdapter}, which a public request chooses, can meet it. Without an active transaction the
 * database would release the lock at once, so that is refused with an exception.
 */
@Component
@RequiredArgsConstructor
public class PostgresTerritoryLockAdapter implements TerritoryLockPort {

    /** Apart from the other namespaces of two-number advisory locks in this database. */
    private static final int NAMESPACE = 2022;
    private static final String LOCK_SQL = "select pg_advisory_xact_lock(?, hashtext(?))";

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void lockWard(String wardCode) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("A territory lock needs an active transaction.");
        }
        // The function returns void, so there is no value to read
        jdbcTemplate.query(LOCK_SQL, (RowCallbackHandler) resultSet -> { }, NAMESPACE, wardCode);
    }
}
