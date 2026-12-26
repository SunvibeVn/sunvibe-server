package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.service.intake.LandlordAttemptChecks;
import vn.sunvibe.property.core.application.shared.lock.LandlordLockPort;
import vn.sunvibe.property.core.infrastructure.persistence.adapter.intake.IntakeTrailRepositoryAdapter;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The limits on attempts with a landlord's number and the locks behind them (property-create paper-owner spec 6.1, 7.6) on a
 * real PostgreSQL. The annotations are the persistence tests' set, so they share one context. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LandlordAttemptPostgresTest {

	private static final String EVIDENCE = "LANDLORD_EVIDENCE_TRIED";
	private static final String CONTACT = "LANDLORD_CONTACT_TRIED";
	private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);

	@Autowired
	private LandlordAttemptChecks attempts;

	@Autowired
	private LandlordLockPort locks;

	@Autowired
	private IdGenerator<String> ids;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private void inTransaction(Runnable work) {
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> work.run());
	}

	private void attempt(String userId, String leadId) {
		inTransaction(() -> attempts.requireWithinLimits(userId, leadId, NOW));
	}

	private void assertOverLimit(String userId, String leadId) {
		int before = rowsOf(userId);
		IntakeRefusedException refusal = assertThrows(IntakeRefusedException.class, () -> attempt(userId, leadId));
		assertEquals(IntakeError.LANDLORD_EVIDENCE_LIMIT, refusal.error());
		assertEquals(429, refusal.error().status());
		assertEquals(before, rowsOf(userId), "an attempt over the limit is not counted");
	}

	private void rows(int count, String userId, String leadId, String action, Instant at) {
		for (int i = 0; i < count; i++) {
			jdbc.update("insert into inventory_access_logs (user_id, lead_id, action, accessed_at) values (?, ?, ?, ?)", userId,
					leadId, action, Timestamp.from(at));
		}
	}

	private int rowsOf(String userId) {
		return jdbc.queryForObject("select count(*) from inventory_access_logs where user_id = ?", Integer.class, userId);
	}

	@Test
	void attempt_eleventhOnLead_429() {
		String user = ids.generateId();
		String lead = ids.generateId();
		for (int i = 0; i < 10; i++) {
			attempt(user, lead);
		}
		assertEquals(10, jdbc.queryForObject("select count(*) from inventory_access_logs where user_id = ? and lead_id = ?"
				+ " and action = ? and accessed_at = ? and intake_id is null and party_id is null", Integer.class, user, lead,
				EVIDENCE, Timestamp.from(NOW)));

		assertOverLimit(user, lead);
		assertOverLimit(ids.generateId(), lead);
		attempt(user, ids.generateId());
	}

	@Test
	void attempt_thirtyFirstOfUser_429() {
		String user = ids.generateId();
		String lead = ids.generateId();
		rows(20, user, ids.generateId(), EVIDENCE, NOW.minus(Duration.ofMinutes(59)));
		rows(9, user, lead, CONTACT, NOW.minus(Duration.ofMinutes(1)));
		rows(5, user, lead, "BLOCK_READ", NOW);

		attempt(user, lead);

		assertOverLimit(user, lead);
		attempt(ids.generateId(), lead);
	}

	/** A contact change counts for its user and never closes the lead to its Sale. */
	@Test
	void attempt_contactChanges_doNotCountOnTheLead() {
		String lead = ids.generateId();
		rows(12, ids.generateId(), lead, CONTACT, NOW);

		attempt(ids.generateId(), lead);
	}

	@Test
	void attempt_olderThanTheWindow_doesNotCount() {
		String lead = ids.generateId();
		rows(10, ids.generateId(), lead, EVIDENCE, NOW.minus(Duration.ofHours(24)));
		rows(9, ids.generateId(), lead, EVIDENCE, NOW.minus(Duration.ofHours(24)).plusSeconds(1));
		attempt(ids.generateId(), lead);
		assertOverLimit(ids.generateId(), lead);

		String user = ids.generateId();
		rows(30, user, ids.generateId(), EVIDENCE, NOW.minus(Duration.ofMinutes(60)));
		rows(29, user, ids.generateId(), CONTACT, NOW.minus(Duration.ofMinutes(60)).plusSeconds(1));
		attempt(user, ids.generateId());
		assertOverLimit(user, ids.generateId());
	}

	@Test
	void attempt_overLimit_storesNoRow() {
		String user = ids.generateId();
		String lead = ids.generateId();
		rows(10, user, lead, EVIDENCE, NOW);

		for (int i = 0; i < 3; i++) {
			assertOverLimit(user, lead);
		}
		assertEquals(10, rowsOf(user));
	}

	@Test
	void attempt_parallel_neverPassesTheLimit() throws Exception {
		String user = ids.generateId();
		String lead = ids.generateId();
		int requests = 12;
		CyclicBarrier start = new CyclicBarrier(requests);
		ExecutorService executor = Executors.newFixedThreadPool(requests);
		try {
			List<Future<Boolean>> answers = new ArrayList<>();
			for (int i = 0; i < requests; i++) {
				answers.add(executor.submit(() -> {
					start.await(20, TimeUnit.SECONDS);
					try {
						attempt(user, lead);
						return true;
					} catch (IntakeRefusedException refused) {
						assertEquals(IntakeError.LANDLORD_EVIDENCE_LIMIT, refused.error());
						return false;
					}
				}));
			}
			int passed = 0;
			for (Future<Boolean> answer : answers) {
				passed += answer.get(60, TimeUnit.SECONDS) ? 1 : 0;
			}
			assertEquals(10, passed);
			assertEquals(10, rowsOf(user));
		} finally {
			executor.shutdownNow();
		}
	}

	@Test
	void locks_withoutTransaction_throw() {
		assertThrows(IllegalStateException.class, () -> locks.tryNumber("+84990000001"));
		assertThrows(IllegalStateException.class, () -> locks.withinRecordWait(() -> ""));
		assertThrows(IllegalStateException.class, () -> locks.lockAttemptsOf("user"));
	}

	/** Held until the transaction ends, by its number, and apart from the lock of a user with the same text. */
	@Test
	void number_heldByAnother_isNotWaitedFor() throws Exception {
		String phone = "+84990000002";
		ExecutorService executor = Executors.newSingleThreadExecutor();
		try {
			inTransaction(() -> {
				assertTrue(locks.tryNumber(phone));
				locks.lockAttemptsOf("other " + phone);
				boolean[] answers = new boolean[2];
				Future<?> other = executor.submit(() -> inTransaction(() -> {
					answers[0] = locks.tryNumber(phone);
					answers[1] = locks.tryNumber("+84990000003");
					locks.lockAttemptsOf(phone);
				}));
				try {
					other.get(20, TimeUnit.SECONDS);
				} catch (Exception e) {
					throw new IllegalStateException(e);
				}
				assertFalse(answers[0]);
				assertTrue(answers[1]);
			});
			inTransaction(() -> assertTrue(locks.tryNumber(phone), "free after the first transaction"));
		} finally {
			executor.shutdownNow();
		}
	}

	/** The limit is that of the one wait (SV-472); before, it held for the rest of the transaction. */
	@Test
	void recordWait_boundsTheOneWaitOnly() {
		inTransaction(() -> {
			assertEquals("3s", locks.withinRecordWait(() -> jdbc.queryForObject("show lock_timeout", String.class)));
			assertEquals("0", jdbc.queryForObject("show lock_timeout", String.class));
		});
		inTransaction(() -> assertEquals("0", jdbc.queryForObject("show lock_timeout", String.class)));
	}

	/**
	 * The two counts as the application prepares them. The generic plan is the point: a plan made for one value knows the action
	 * and would use the index either way.
	 */
	@Test
	void limitQueries_useThePartialIndexes() {
		assertTrue(genericPlan(IntakeTrailRepositoryAdapter.EVIDENCE_ATTEMPTS_ON_LEAD_SQL, 2)
				.contains("idx_inventory_access_logs_landlord_lead"));
		assertTrue(genericPlan(IntakeTrailRepositoryAdapter.ATTEMPTS_OF_USER_SQL, 2)
				.contains("idx_inventory_access_logs_landlord_user"));
		for (String ofOneLead : List.of(
				IntakeTrailRepositoryAdapter.REFUSED_ACCEPTANCES_SQL,
				IntakeTrailRepositoryAdapter.DENIED_CHECKS_SQL)) {
			assertTrue(genericPlan(ofOneLead, 3).contains("idx_inventory_access_logs_landlord"), ofOneLead);
		}
		assertTrue(genericPlan(IntakeTrailRepositoryAdapter.STAFF_PHONES_ON_LEAD_SQL, 1)
				.contains("idx_inventory_access_logs_landlord_lead"));

		String actionAsParameter = IntakeTrailRepositoryAdapter.EVIDENCE_ATTEMPTS_ON_LEAD_SQL.replace("'" + EVIDENCE + "'", "?");
		assertFalse(genericPlan(actionAsParameter, 3).contains("idx_inventory_access_logs_landlord"),
				"the plan is not generic, so this test proves nothing");
	}

	private String genericPlan(String sql, int parameters) {
		String numbered = sql;
		for (int i = 1; i <= parameters; i++) {
			numbered = numbered.replaceFirst("\\?", "\\$" + i);
		}
		String statement = numbered;
		StringBuilder plan = new StringBuilder();
		inTransaction(() -> {
			jdbc.execute("set local enable_seqscan = off");
			jdbc.execute("set local plan_cache_mode = force_generic_plan");
			jdbc.execute("prepare limit_query as " + statement);
			String values = List.of("'x'", "'x', '2026-12-24T00:00:00Z'", "'x', '" + EVIDENCE + "', '2026-12-24T00:00:00Z'")
					.get(parameters - 1);
			jdbc.queryForList("explain execute limit_query(" + values + ")", String.class)
					.forEach(line -> plan.append(line).append('\n'));
			jdbc.execute("deallocate limit_query");
		});
		return plan.toString();
	}
}
