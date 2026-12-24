package vn.sunvibe.survey.core.infrastructure.persistence.adapter.checklist;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.sunvibe.survey.core.application.shared.checklist.ChecklistSaveLockPort;

import java.sql.SQLException;
import java.time.Duration;

/** {@link ChecklistSaveLockPort} with PostgreSQL's {@code lock_timeout}, which ends with the transaction. */
@Component
public class PostgresChecklistSaveLockAdapter implements ChecklistSaveLockPort {

    /** SQLSTATE lock_not_available. */
    private static final String LOCK_NOT_AVAILABLE = "55P03";
    private static final Duration SHORTEST = Duration.ofMillis(100);
    private static final Duration LONGEST = Duration.ofSeconds(30);

    private final JdbcTemplate jdbcTemplate;
    private final String boundWaitSql;

    public PostgresChecklistSaveLockAdapter(JdbcTemplate jdbcTemplate,
            @Value("${app.survey.checklist.save-lock-wait:3s}") Duration wait) {
        // PostgreSQL reads 0 as no limit, and a number without a unit is read as milliseconds
        if (wait.compareTo(SHORTEST) < 0 || wait.compareTo(LONGEST) > 0) {
            throw new IllegalArgumentException("app.survey.checklist.save-lock-wait is 100 ms to 30 s.");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.boundWaitSql = "set local lock_timeout = " + wait.toMillis();
    }

    @Override
    public void boundWait() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The limit of a lock wait needs an active transaction.");
        }
        jdbcTemplate.execute(boundWaitSql);
    }

    @Override
    public boolean isWaitEnded(RuntimeException failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && LOCK_NOT_AVAILABLE.equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }
}
