package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import vn.sunvibe.shared.generator.id.SnowflakeIdGenerator;

/**
 * What the id generator reads at the start: the highest id the database holds (SV-460: a restart while the clock is
 * behind; SV-501: an id near the end of BIGINT) and its node id (SV-100). Needs Docker. No other class uses this context,
 * so it leaves Spring's cache when done.
 */
@SpringBootTest(classes = SnowflakeIdGeneratorPostgresTest.GeneratorOnly.class,
		webEnvironment = SpringBootTest.WebEnvironment.NONE,
		properties = {"spring.flyway.enabled=true", "ID_GENERATOR_NODE_ID=7"})
@ActiveProfiles("test")
@DirtiesContext
@ExtendWith(OutputCaptureExtension.class)
class SnowflakeIdGeneratorPostgresTest {

	private static final long EPOCH = 1_288_834_974_657L;

	@Autowired
	private SnowflakeIdGenerator configured;

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void start_nodeIdOfTheConfiguration_isInTheIds() {
		assertEquals(7, configured.generateId() >> 12 & 31);
	}

	/** The clock was hours ahead when the rows were written; the highest of all tables counts. SV-501: days are logged. */
	@Test
	void start_storedIdsAheadOfTheClock_goesOnAfterTheHighest(CapturedOutput output) {
		long audit = idAt(Instant.now().plus(Duration.ofHours(1)));
		long other = idAt(Instant.now().plus(Duration.ofHours(2)));
		jdbc.update("insert into auth_audit_events (id, event_type, occurred_at) values (?, 'TEST', ?)", audit,
				Timestamp.from(Instant.now()));
		try {
			assertTrue(new SnowflakeIdGenerator(1, jdbc).generateId() > audit, "after the audit row");

			jdbc.execute("create table \"Other rows\" (id bigint primary key)");
			jdbc.update("insert into \"Other rows\" values (?)", other);
			assertTrue(new SnowflakeIdGenerator(1, jdbc).generateId() > other, "after the other row");
			assertFalse(output.getAll().contains("ID_STORED_AHEAD"), "two hours are no odd id");

			jdbc.update("insert into \"Other rows\" values (?)", idAt(Instant.now().plus(Duration.ofDays(2))));
			new SnowflakeIdGenerator(1, jdbc);
			assertTrue(output.getAll().contains("ID_STORED_AHEAD the highest id of [Other rows] "), "two days are");
		} finally {
			jdbc.execute("drop table if exists \"Other rows\"");
			jdbc.update("delete from auth_audit_events where id = ?", audit);
		}
	}

	/** SV-501: an id the next one would overflow after stops the start, and the message names its table. */
	@Test
	void start_storedIdAtTheEndOfBigint_refusedWithTheTable() {
		jdbc.execute("create table \"Other rows\" (id bigint primary key)");
		try {
			jdbc.update("insert into \"Other rows\" values (?)", Long.MAX_VALUE);

			IllegalStateException refused = assertThrows(IllegalStateException.class,
					() -> new SnowflakeIdGenerator(1, jdbc));

			assertTrue(refused.getMessage().contains("[Other rows]"), refused.getMessage());
		} finally {
			jdbc.execute("drop table \"Other rows\"");
		}
	}

	@Test
	void start_noStoredId_takesTheTimeOfTheClock() {
		long before = System.currentTimeMillis();

		long time = (new SnowflakeIdGenerator(1, jdbc).generateId() >> 22) + EPOCH;

		assertTrue(time >= before && time <= before + 60_000, "the id's time " + time + ", the clock " + before);
	}

	private static long idAt(Instant time) {
		return time.toEpochMilli() - EPOCH << 22 | 1L << 17 | 1L << 12;
	}

	@Configuration(proxyBeanMethods = false)
	@ImportAutoConfiguration({DataSourceAutoConfiguration.class, JdbcTemplateAutoConfiguration.class})
	@Import({PostgresContainerConfig.class, SnowflakeIdGenerator.class})
	static class GeneratorOnly {
	}
}
