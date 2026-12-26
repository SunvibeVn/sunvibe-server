package vn.sunvibe.property.core.infrastructure.persistence.adapter.party;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.sunvibe.property.core.application.shared.lock.LandlordLockPort;
import vn.sunvibe.property.core.infrastructure.persistence.support.ShortRowWait;

import java.util.function.Supplier;

/**
 * PostgreSQL implementation of {@link LandlordLockPort}: transaction-level advisory locks on (namespace, hash of the text), so
 * the commit or rollback of the caller releases them. Without a transaction the database would release them at once and
 * protect nothing, so that is refused.
 */
@Component
@RequiredArgsConstructor
public class PostgresLandlordLockAdapter implements LandlordLockPort {

    /** Each keeps its locks apart from every other advisory lock of the database. */
    private static final int NUMBER_NAMESPACE = 0x4C4C504E;
    private static final int ATTEMPT_NAMESPACE = 0x4C4C5452;
    private static final String TRY_LOCK_SQL = "select pg_try_advisory_xact_lock(?, hashtext(?))";
    private static final String LOCK_SQL = "select pg_advisory_xact_lock(?, hashtext(?))";

    private final JdbcTemplate jdbcTemplate;
    private final ShortRowWait rowWait;

    @Override
    public boolean tryNumber(String phone) {
        requireTransaction();
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(TRY_LOCK_SQL, Boolean.class, NUMBER_NAMESPACE, phone));
    }

    @Override
    public <T> T withinRecordWait(Supplier<T> lock) {
        requireTransaction();
        return rowWait.within(lock);
    }

    @Override
    public void lockAttemptsOf(String userId) {
        requireTransaction();
        jdbcTemplate.query(LOCK_SQL, (RowCallbackHandler) resultSet -> { }, ATTEMPT_NAMESPACE, userId);
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("A landlord lock needs an active transaction.");
        }
    }
}
