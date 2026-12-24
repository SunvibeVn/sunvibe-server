package vn.sunvibe.survey.core.infrastructure.persistence.adapter.checklist;

import org.hibernate.TransactionException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.sunvibe.survey.core.application.shared.checklist.ChecklistSaveLockPort;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.time.Duration;
import java.util.function.Predicate;

/**
 * {@link ChecklistSaveLockPort} with PostgreSQL's {@code lock_timeout} and {@code statement_timeout}, which end with the
 * transaction, and the timeout of the transaction manager. PostgreSQL's own timeout of a transaction would close the
 * connection.
 */
@Component
public class PostgresChecklistSaveLockAdapter implements ChecklistSaveLockPort {

    /** SQLSTATE lock_not_available. */
    private static final String LOCK_NOT_AVAILABLE = "55P03";
    /** SQLSTATE query_canceled: a statement that has no time left, or one that somebody else cancelled. */
    private static final String QUERY_CANCELED = "57014";
    private static final Duration SHORTEST = Duration.ofMillis(100);
    private static final Duration LONGEST = Duration.ofSeconds(30);
    private static final Duration LONGEST_BOUND = Duration.ofSeconds(60);
    /** The time that is left is rounded down to whole seconds, so a statement may end this much before the bound. */
    private static final Duration ROUNDING = Duration.ofSeconds(1);

    private final JdbcTemplate jdbcTemplate;
    private final String boundWaitSql;
    private final Duration bound;

    public PostgresChecklistSaveLockAdapter(JdbcTemplate jdbcTemplate,
            @Value("${app.survey.checklist.save-lock-wait:3s}") Duration wait,
            @Value("${app.survey.checklist.save-bound:10s}") Duration bound) {
        // PostgreSQL reads 0 as no limit, and a number without a unit is read as milliseconds
        if (wait.compareTo(SHORTEST) < 0 || wait.compareTo(LONGEST) > 0) {
            throw new IllegalArgumentException("app.survey.checklist.save-lock-wait is 100 ms to 30 s.");
        }
        if (bound.compareTo(wait) < 0 || bound.compareTo(LONGEST_BOUND) > 0 || bound.getNano() != 0) {
            throw new IllegalArgumentException("app.survey.checklist.save-bound is in whole seconds, from save-lock-wait"
                    + " to 60 s.");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.boundWaitSql = "set local lock_timeout = " + wait.toMillis();
        this.bound = bound;
    }

    @Override
    public int boundSeconds() {
        return (int) bound.toSeconds();
    }

    @Override
    public void boundWait() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The limit of a lock wait needs an active transaction.");
        }
        jdbcTemplate.execute(boundWaitSql + "; set local statement_timeout = " + millisLeft());
    }

    /** What the transaction has left; without a timeout of its own, the whole bound. */
    private long millisLeft() {
        DataSource dataSource = jdbcTemplate.getDataSource();
        return dataSource != null
                && TransactionSynchronizationManager.getResource(dataSource) instanceof ConnectionHolder holder
                && holder.hasTimeout() ? holder.getTimeToLiveInMillis() : bound.toMillis();
    }

    @Override
    public boolean isWaitEnded(RuntimeException failure) {
        return isCausedBy(failure, cause -> hasState(cause, LOCK_NOT_AVAILABLE));
    }

    @Override
    public boolean isBoundReached(RuntimeException failure, Duration ran) {
        return isCausedBy(failure, cause -> cause instanceof TransactionTimedOutException)
                || ran.compareTo(bound.minus(ROUNDING)) >= 0 && !isCausedBy(failure, PostgresChecklistSaveLockAdapter::isFailedCommit)
                && isCausedBy(failure, cause -> hasState(cause, QUERY_CANCELED) || isOutOfTime(cause));
    }

    /** Hibernate's refusal of the next statement. */
    private static boolean isOutOfTime(Throwable cause) {
        return cause instanceof TransactionException && cause.getCause() == null;
    }

    /** Also a begin or a rollback; nobody knows whether the save is stored. */
    private static boolean isFailedCommit(Throwable cause) {
        return cause instanceof TransactionException && cause.getCause() != null;
    }

    private static boolean isCausedBy(RuntimeException failure, Predicate<Throwable> test) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (test.test(cause)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasState(Throwable cause, String state) {
        return cause instanceof SQLException sql && state.equals(sql.getSQLState());
    }
}
