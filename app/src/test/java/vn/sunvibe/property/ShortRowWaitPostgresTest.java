package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.property.core.application.shared.lock.LandlordLockPort;
import vn.sunvibe.property.core.application.shared.lock.WardCreateLockPort;
import vn.sunvibe.property.core.domain.exception.IntakeConflictException;

/**
 * The two waits with a limit of their own, for a landlord's record and for the row of the owner (property-create paper-owner
 * spec 6.1, intake spec 5.3), on a real PostgreSQL: the limit is that of the one wait and not of what the transaction waits
 * for afterwards (SV-472). The annotations are the persistence tests' set, so they share one context. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ShortRowWaitPostgresTest {

	@Autowired
	private LandlordLockPort landlords;

	@Autowired
	private WardCreateLockPort wards;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private List<UnaryOperator<Supplier<String>>> waits() {
		return List.of(lock -> () -> landlords.withinRecordWait(lock), lock -> () -> wards.withinOwnerRowWait(lock));
	}

	private String limit() {
		return jdbc.queryForObject("show lock_timeout", String.class);
	}

	private void inTransaction(Runnable work) {
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> work.run());
	}

	@Test
	void wait_hasThreeSeconds_andGivesTheLimitBeforeItBack() {
		for (UnaryOperator<Supplier<String>> wait : waits()) {
			inTransaction(() -> {
				jdbc.execute("set local lock_timeout = '1234ms'");
				assertEquals("3s", wait.apply(this::limit).get(), "during the wait");
				assertEquals("1234ms", limit(), "after the wait");
			});
			inTransaction(() -> assertEquals("0", limit(), "the next transaction"));
		}
	}

	/** Only a wait that ended is the conflict, and it does not name its cause, which the command would read as its own wait. */
	@Test
	void wait_ended_isAConflictWithoutACause_andOtherFailuresPass() {
		RuntimeException constraint = new DataIntegrityViolationException("x");
		RuntimeException deadlock = new DeadlockLoserDataAccessException("x", new java.sql.SQLException("x", "40P01"));
		RuntimeException bound = new QueryTimeoutException("x", new java.sql.SQLException("x", "57014"));
		for (UnaryOperator<Supplier<String>> wait : waits()) {
			assertNull(assertThrows(IntakeConflictException.class, () -> inTransaction(() -> wait.apply(() -> {
				jdbc.execute("do $$ begin raise exception 'held' using errcode = '55P03'; end $$");
				return "";
			}).get())).getCause());
			for (RuntimeException other : List.of(constraint, deadlock, bound)) {
				assertEquals(other, assertThrows(RuntimeException.class, () -> inTransaction(() -> wait.apply(() -> {
					throw other;
				}).get())));
			}
		}
	}

	@Test
	void wait_withoutTransaction_throws() {
		for (UnaryOperator<Supplier<String>> wait : waits()) {
			assertThrows(IllegalStateException.class, () -> wait.apply(() -> "").get());
		}
	}
}
