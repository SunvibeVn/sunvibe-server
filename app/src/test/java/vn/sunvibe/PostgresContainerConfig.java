package vn.sunvibe;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.springframework.boot.flyway.autoconfigure.FlywayConnectionDetails;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The PostgreSQL of the API tests: one container for the whole test JVM, and a new database on it for each Spring
 * context, so a context never sees another context's rows (SV-175). The container is not a bean: closing one context
 * must not stop the server the others use. Testcontainers removes it when the JVM ends.
 *
 * <p>Which database a context gets (SV-322): with Flyway off (the test profile's value) an empty one. With Flyway on, a
 * copy of {@code sunvibe_template}, a database migrated once per JVM from {@code classpath:db/migration}, the location
 * Spring's Flyway uses; the context's own Flyway still runs over the copy, validates it and applies what it lacks. A
 * Flyway-on context gets an empty database, which its own Flyway migrates, when it sets {@link #EMPTY_DATABASE} (as
 * FlywayPostgresMigrationTest does), {@code spring.flyway.target} or {@code spring.flyway.locations}: the template holds
 * every migration of the default location.
 *
 * <p>The pool keeps its size from {@code application.yml}; {@code src/test/resources/config/application.yml} only lowers
 * its idle connections, because the cached contexts share one server. A test that reads cluster-wide views such as
 * {@code pg_locks} filters them by {@code current_database()}.
 */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresContainerConfig {

	/** A property for {@code @SpringBootTest(properties)}: the context's Flyway migrates an empty database. */
	public static final String EMPTY_DATABASE = "sunvibe.test.postgres.database=empty";

	/** The PostgreSQL of every test, also of those that start a container of their own: the release of docker/test-env. */
	public static final DockerImageName IMAGE = DockerImageName.parse("postgres:17.12-alpine");

	@Bean
	PostgresTestDatabase postgresTestDatabase(Environment environment) {
		boolean migrated = environment.getProperty("spring.flyway.enabled", Boolean.class, true)
				&& !"empty".equals(environment.getProperty("sunvibe.test.postgres.database"))
				&& !environment.containsProperty("spring.flyway.target")
				&& !environment.containsProperty("spring.flyway.locations");
		return SharedServer.newDatabase(migrated);
	}

	@Bean
	JdbcConnectionDetails postgresConnectionDetails(PostgresTestDatabase database) {
		return new JdbcConnectionDetails() {

			@Override
			public String getUsername() {
				return database.container().getUsername();
			}

			@Override
			public String getPassword() {
				return database.container().getPassword();
			}

			@Override
			public String getJdbcUrl() {
				return database.jdbcUrl();
			}
		};
	}

	/**
	 * Flyway migrates on its own connection, outside the pool, as {@code @ServiceConnection} made it do: a context with a
	 * pool of one (MediaCreatePoolOfOnePostgresTest) could not start otherwise.
	 */
	@Bean
	FlywayConnectionDetails postgresFlywayConnectionDetails(PostgresTestDatabase database) {
		return new FlywayConnectionDetails() {

			@Override
			public String getUsername() {
				return database.container().getUsername();
			}

			@Override
			public String getPassword() {
				return database.container().getPassword();
			}

			@Override
			public String getJdbcUrl() {
				return database.jdbcUrl();
			}
		};
	}

	/**
	 * The database of one Spring context on the shared server. The seed tests run psql in {@link #container()} against
	 * {@link #name()}.
	 */
	public record PostgresTestDatabase(PostgreSQLContainer container, String name, String jdbcUrl) {
	}

	/** Starts the server on first use; the holder idiom keeps tests without PostgreSQL from starting it. */
	private static final class SharedServer {

		/**
		 * Up to 16 cached contexts (src/test/resources/spring.properties caps Spring's cache) share the server. Each
		 * keeps 2 idle connections (src/test/resources/config/application.yml), about 32, while the running class may
		 * fill its pool of 20 and a race test opens its own connections besides; the default of 100 leaves too little
		 * room for that.
		 */
		private static final int MAX_CONNECTIONS = 500;
		private static final String TEMPLATE = "sunvibe_template";
		private static final PostgreSQLContainer CONTAINER = start();
		private static final AtomicInteger DATABASES = new AtomicInteger();
		/** Set only once the template is migrated; a failed build leaves it unset, so the next request builds again. */
		private static boolean templateReady;

		private static PostgreSQLContainer start() {
			PostgreSQLContainer container = new PostgreSQLContainer(IMAGE)
					.withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=" + MAX_CONNECTIONS);
			container.start();
			return container;
		}

		static synchronized PostgresTestDatabase newDatabase(boolean fromTemplate) {
			if (fromTemplate && !templateReady) {
				buildTemplate();
				templateReady = true;
			}
			String name = "context_" + DATABASES.incrementAndGet();
			try {
				// PostgreSQL copies a template only while no session is connected to it; Flyway closed its own
				execute("CREATE DATABASE " + name + (fromTemplate ? " TEMPLATE " + TEMPLATE : ""));
			} catch (SQLException e) {
				throw new IllegalStateException("could not create the test database " + name, e);
			}
			return new PostgresTestDatabase(CONTAINER, name, url(name));
		}

		/** Each attempt starts from nothing, so a half-built template of a failed attempt is never copied. */
		private static void buildTemplate() {
			try {
				execute("DROP DATABASE IF EXISTS " + TEMPLATE);
				execute("CREATE DATABASE " + TEMPLATE);
				Flyway.configure()
						.dataSource(url(TEMPLATE), CONTAINER.getUsername(), CONTAINER.getPassword())
						.locations("classpath:db/migration")
						.load()
						.migrate();
			} catch (SQLException | FlywayException e) {
				throw new IllegalStateException("could not build the template database", e);
			}
		}

		private static void execute(String sql) throws SQLException {
			try (Connection admin = DriverManager.getConnection(CONTAINER.getJdbcUrl(), CONTAINER.getUsername(),
					CONTAINER.getPassword()); Statement statement = admin.createStatement()) {
				statement.execute(sql);
			}
		}

		/** The container's own URL with another database name; its parameters stay. */
		private static String url(String name) {
			String url = CONTAINER.getJdbcUrl().replaceFirst("/" + CONTAINER.getDatabaseName() + "(\\?|$)",
					"/" + name + "$1");
			if (url.equals(CONTAINER.getJdbcUrl())) {
				// The contexts would share the default database without a word
				throw new IllegalStateException("could not name the database " + name + " in " + url);
			}
			return url;
		}
	}
}
