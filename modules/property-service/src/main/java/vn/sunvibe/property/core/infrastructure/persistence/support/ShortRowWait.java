package vn.sunvibe.property.core.infrastructure.persistence.support;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.domain.exception.IntakeConflictException;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.util.function.Supplier;

/**
 * One wait for a row lock whose end the specs answer with a conflict after 3 seconds, whatever limit the command has for its
 * other waits (property-create intake spec 5.3, paper-owner spec 6.1).
 */
@Component
@RequiredArgsConstructor
public class ShortRowWait {

    private static final String LIMIT_SQL = "select current_setting('lock_timeout')";
    private static final String SET_LIMIT_SQL = "select set_config('lock_timeout', ?, true)";
    private static final String LIMIT = "3s";

    private final JdbcTemplate jdbcTemplate;
    private final LockWaitPort lockWaits;

    /** Only inside a transaction, which the limit ends with. */
    public <T> T within(Supplier<T> lock) {
        String limitBefore = jdbcTemplate.queryForObject(LIMIT_SQL, String.class);
        jdbcTemplate.queryForObject(SET_LIMIT_SQL, String.class, LIMIT);
        T taken;
        try {
            taken = lock.get();
        } catch (RuntimeException e) {
            if (lockWaits.isWaitEnded(e)) {
                // Without its cause: the command would read it as one of its own waits
                throw new IntakeConflictException();
            }
            throw e;
        }
        jdbcTemplate.queryForObject(SET_LIMIT_SQL, String.class, limitBefore);
        return taken;
    }
}
