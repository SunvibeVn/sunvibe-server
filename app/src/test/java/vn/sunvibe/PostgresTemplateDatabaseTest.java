package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.util.Arrays;
import java.util.Comparator;
import java.util.function.Function;

import org.flywaydb.core.api.MigrationVersion;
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

import vn.sunvibe.config.FlywayConnectionConfig;

/**
 * SV-322: a context with Flyway on starts on a copy of the one migrated template database of the test JVM, so its own
 * Flyway applies nothing at start; a context that opts out, or sets a Flyway target or locations, gets an empty
 * database its own Flyway migrates. Times are read from the server's clock only, as the {@code timestamp} that
 * {@code flyway_schema_history.installed_on} is, so the JVM's clock plays no part.
 */
class PostgresTemplateDatabaseTest {

	@Test
	void flywayOnContext_startsFromTheTemplate_appliesNoMigrationAtStart() {
		Timestamp instant = instantAfterTheTemplateExists();

		Timestamp lastInstalled = read(FlywayOnContext.class,
				jdbc -> jdbc.queryForObject("select max(installed_on) from flyway_schema_history", Timestamp.class));

		assertTrue(lastInstalled.before(instant),
				"a migration was installed at " + lastInstalled + ", after the instant " + instant);
	}

	@Test
	void emptyDatabaseProperty_migratesFromEmptyAtStart() {
		Timestamp instant = instantAfterTheTemplateExists();

		Timestamp firstInstalled = read(EmptyDatabaseContext.class, PostgresTemplateDatabaseTest::firstInstalled);

		assertTrue(firstInstalled.after(instant),
				"the first migration was installed at " + firstInstalled + ", before the instant " + instant);
	}

	@Test
	void flywayTargetProperty_getsAnEmptyDatabase() {
		instantAfterTheTemplateExists();

		MigrationVersion last = read(FlywayTargetContext.class, jdbc -> jdbc
				.queryForList("select version from flyway_schema_history where success and version is not null",
						String.class)
				.stream()
				.map(MigrationVersion::fromVersion)
				.max(Comparator.naturalOrder())
				.orElseThrow());

		assertEquals(MigrationVersion.fromVersion("202611201000"), last);
	}

	@Test
	void flywayLocationsProperty_migratesFromEmptyAtStart() {
		Timestamp instant = instantAfterTheTemplateExists();

		Timestamp firstInstalled = read(FlywayLocationsContext.class, PostgresTemplateDatabaseTest::firstInstalled);

		assertTrue(firstInstalled.after(instant),
				"the first migration was installed at " + firstInstalled + ", before the instant " + instant);
	}

	/** It proves that Spring's own Flyway builds the whole schema from nothing, so it must not start on a copy. */
	@Test
	void flywayPostgresMigrationTest_declaresAnEmptyDatabase() {
		String[] properties = FlywayPostgresMigrationTest.class.getAnnotation(SpringBootTest.class).properties();

		assertTrue(Arrays.asList(properties).contains(PostgresContainerConfig.EMPTY_DATABASE),
				"FlywayPostgresMigrationTest properties: " + Arrays.toString(properties));
	}

	/** Loads a Flyway-on context first, so that the template exists, and reads the server's clock through it. */
	private static Timestamp instantAfterTheTemplateExists() {
		return read(TemplateContext.class,
				jdbc -> jdbc.queryForObject("select clock_timestamp()::timestamp", Timestamp.class));
	}

	private static Timestamp firstInstalled(JdbcTemplate jdbc) {
		return jdbc.queryForObject("select min(installed_on) from flyway_schema_history", Timestamp.class);
	}

	/** Loads the holder's context, reads through it, and takes it out of Spring's cache again. */
	private static <T> T read(Class<?> holder, Function<JdbcTemplate, T> query) {
		TestContext context = new TestContextManager(holder).getTestContext();
		try {
			return query.apply(context.getApplicationContext().getBean(JdbcTemplate.class));
		} finally {
			context.markApplicationContextDirty(HierarchyMode.EXHAUSTIVE);
		}
	}

	/** The auto-configurations of the application that give it its database and run Flyway over it. */
	@Configuration(proxyBeanMethods = false)
	@ImportAutoConfiguration({ ServiceConnectionAutoConfiguration.class, DataSourceAutoConfiguration.class,
		JdbcTemplateAutoConfiguration.class, FlywayAutoConfiguration.class })
	@Import({ PostgresContainerConfig.class, FlywayConnectionConfig.class })
	static class Probe {
	}

	@SpringBootTest(classes = Probe.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
			properties = { "probe.template=a", "spring.flyway.enabled=true" })
	@ActiveProfiles("test")
	static class TemplateContext {
	}

	@SpringBootTest(classes = Probe.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
			properties = { "probe.template=b", "spring.flyway.enabled=true" })
	@ActiveProfiles("test")
	static class FlywayOnContext {
	}

	@SpringBootTest(classes = Probe.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
			properties = { "probe.template=c", "spring.flyway.enabled=true", PostgresContainerConfig.EMPTY_DATABASE })
	@ActiveProfiles("test")
	static class EmptyDatabaseContext {
	}

	@SpringBootTest(classes = Probe.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
			properties = { "probe.template=d", "spring.flyway.enabled=true", "spring.flyway.target=202611201000" })
	@ActiveProfiles("test")
	static class FlywayTargetContext {
	}

	/** The default location, written out. */
	@SpringBootTest(classes = Probe.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
			properties = { "probe.template=e", "spring.flyway.enabled=true",
				"spring.flyway.locations=classpath:db/migration" })
	@ActiveProfiles("test")
	static class FlywayLocationsContext {
	}
}
