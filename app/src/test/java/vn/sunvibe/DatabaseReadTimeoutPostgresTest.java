package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.SocketTimeoutException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import com.zaxxer.hikari.HikariDataSource;

import vn.sunvibe.config.FlywayConnectionConfig;

/**
 * SV-462: with a read limit set, a statement on the pool ends when the database is silent for longer, and a migration
 * does not, because Flyway has a connection of its own. The pool of one shows that Flyway takes none from it. Needs
 * Docker. No other class uses this context, so it leaves Spring's cache when done.
 */
@SpringBootTest(classes = DatabaseReadTimeoutPostgresTest.PoolAndFlyway.class,
		webEnvironment = SpringBootTest.WebEnvironment.NONE,
		properties = {"spring.flyway.enabled=true", "DB_SOCKET_TIMEOUT_SECONDS=2", "app.command.bound=1s",
				"spring.datasource.hikari.maximum-pool-size=1", "spring.datasource.hikari.minimum-idle=1"})
@ActiveProfiles("test")
@DirtiesContext
class DatabaseReadTimeoutPostgresTest {

	private static final String LONGER_THAN_THE_LIMIT = "select pg_sleep(4)";

	@Autowired
	private DataSource pool;

	@Autowired
	private Flyway flyway;

	@Test
	void pooledStatement_longerThanTheLimit_endsWithATimeout() throws SQLException {
		try (Connection connection = pool.getConnection(); Statement statement = connection.createStatement()) {
			SQLException refused = assertThrows(SQLException.class, () -> statement.execute(LONGER_THAN_THE_LIMIT));

			assertInstanceOf(SocketTimeoutException.class, refused.getCause());
		}
	}

	@Test
	void migrationStatement_longerThanTheLimit_ends() throws SQLException {
		try (Connection connection = migrationConnection(); Statement statement = connection.createStatement()) {
			assertTrue(statement.execute(LONGER_THAN_THE_LIMIT));
		}
	}

	/** The other settings of the pool stay: keep-alive, and no row or key values in an error (application.yml). */
	@Test
	void migrationConnection_keepsTheOtherSettingsOfThePool() throws Exception {
		try (Connection connection = migrationConnection(); Statement statement = connection.createStatement()) {
			assertTrue(DriverSocket.of(connection).getKeepAlive(), "the socket of Flyway has no keep-alive");

			statement.execute("create temporary table once (value text primary key)");
			statement.execute("insert into once values ('private value')");
			SQLException refused = assertThrows(SQLException.class,
					() -> statement.execute("insert into once values ('private value')"));

			assertTrue(refused.getMessage().contains("once_pkey"), refused.getMessage());
			assertFalse(refused.getMessage().contains("private value"), "the message holds the value of the row");
		}
	}

	private Connection migrationConnection() throws SQLException {
		DataSource own = flyway.getConfiguration().getDataSource();
		assertFalse(own.isWrapperFor(HikariDataSource.class), "Flyway uses the pool");
		return own.getConnection();
	}

	@Configuration(proxyBeanMethods = false)
	@ImportAutoConfiguration({DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class})
	@Import({PostgresContainerConfig.class, FlywayConnectionConfig.class})
	static class PoolAndFlyway {
	}
}
