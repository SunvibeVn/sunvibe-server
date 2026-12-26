package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationInfoService;
import org.flywaydb.core.api.MigrationState;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnectionAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext.HierarchyMode;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestContextManager;

import vn.sunvibe.PostgresContainerConfig.PostgresTestDatabase;
import vn.sunvibe.config.FlywayConnectionConfig;

/**
 * SV-322: what the database of a test context holds when the context has started, whichever way
 * {@link PostgresContainerConfig} builds it. A context with Flyway off starts on an empty database; a context with
 * Flyway on holds every migration of the default location, each applied with the checksum Flyway resolves now. The
 * probe contexts load only the database part of the application and leave Spring's cache when done.
 */
class PostgresContextDatabasePinTest {

	/** FlywayPostgresMigrationTest asserts the last 114 scripts of the history; the history holds at least those. */
	private static final int MIGRATIONS_AT_LEAST = 114;

	@Test
	void flywayOffContext_getsAnEmptyDatabase() {
		TestContext context = new TestContextManager(FlywayOffContext.class).getTestContext();
		try {
			JdbcTemplate jdbc = context.getApplicationContext().getBean(JdbcTemplate.class);

			assertEquals(0, jdbc.queryForObject(
					"select count(*) from information_schema.tables where table_schema = 'public'", Integer.class),
					"the database of a context with Flyway off holds tables");
		} finally {
			context.markApplicationContextDirty(HierarchyMode.EXHAUSTIVE);
		}
	}

	@Test
	void flywayOnContext_holdsEveryResolvedMigration() {
		TestContext context = new TestContextManager(FlywayOnContext.class).getTestContext();
		try {
			PostgresTestDatabase database = context.getApplicationContext().getBean(PostgresTestDatabase.class);
			// Reads only: neither info() nor validateWithResult() migrates
			Flyway flyway = Flyway.configure()
					.locations("classpath:db/migration")
					.dataSource(database.jdbcUrl(), database.container().getUsername(), database.container().getPassword())
					.load();
			MigrationInfoService info = flyway.info();

			assertEquals(List.of(), scripts(info.pending()), "migrations the context's database lacks");
			List<String> notSucceeded = Arrays.stream(info.all())
					.filter(migration -> migration.getState() != MigrationState.SUCCESS)
					.map(migration -> migration.getVersion() + " " + migration.getState())
					.toList();
			assertEquals(List.of(), notSucceeded, "migrations in another state than SUCCESS");
			assertTrue(info.applied().length >= MIGRATIONS_AT_LEAST, "applied: " + info.applied().length);
			assertTrue(flyway.validateWithResult().validationSuccessful,
					"the applied migrations differ from the resolved ones");
		} finally {
			context.markApplicationContextDirty(HierarchyMode.EXHAUSTIVE);
		}
	}

	private static List<String> scripts(MigrationInfo[] migrations) {
		return Arrays.stream(migrations).map(MigrationInfo::getScript).toList();
	}

	/** The auto-configurations of the application that give it its database and run Flyway over it. */
	@Configuration(proxyBeanMethods = false)
	@ImportAutoConfiguration({ ServiceConnectionAutoConfiguration.class, DataSourceAutoConfiguration.class,
		JdbcTemplateAutoConfiguration.class, FlywayAutoConfiguration.class })
	@Import({ PostgresContainerConfig.class, FlywayConnectionConfig.class })
	static class Probe {
	}

	/** Flyway stays off, as the test profile sets it. */
	@SpringBootTest(classes = Probe.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
			properties = "probe.pin=off")
	@ActiveProfiles("test")
	static class FlywayOffContext {
	}

	@SpringBootTest(classes = Probe.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
			properties = { "probe.pin=on", "spring.flyway.enabled=true" })
	@ActiveProfiles("test")
	static class FlywayOnContext {
	}
}
