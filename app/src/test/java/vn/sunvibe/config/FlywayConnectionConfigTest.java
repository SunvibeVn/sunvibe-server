package vn.sunvibe.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.sql.SQLException;
import java.time.Duration;

import javax.sql.DataSource;

import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

import com.zaxxer.hikari.HikariDataSource;

/** SV-462: what stops the start before Flyway has migrated, and what Flyway's connections take from the pool. */
class FlywayConnectionConfigTest {

	private static final String URL = "jdbc:postgresql://localhost:5432/unused";
	private static final Duration COMMAND_BOUND = Duration.ofSeconds(10);

	@ParameterizedTest
	@ValueSource(strings = { "0", "11", "3600" })
	void readLimit_noneOrAboveTheBoundOfACommand_isNotForFlyway(String limit) {
		HikariDataSource pool = pool(URL);
		pool.addDataSourceProperty("socketTimeout", limit);
		pool.addDataSourceProperty("tcpKeepAlive", "true");

		SimpleDriverDataSource own = (SimpleDriverDataSource) flywaySource(pool);

		assertFalse(own.getConnectionProperties().containsKey("socketTimeout"), "Flyway has the read limit");
		assertEquals("true", own.getConnectionProperties().getProperty("tcpKeepAlive"));
		assertEquals(limit, pool.getDataSourceProperties().getProperty("socketTimeout"), "the pool lost its limit");
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "30s", "-1", "1", "10", "2147484" })
	void readLimit_unusable_stopsTheStartAndNamesTheVariable(String limit) {
		HikariDataSource pool = pool(URL);
		pool.addDataSourceProperty("socketTimeout", limit);

		IllegalStateException refused = assertThrows(IllegalStateException.class, () -> flywaySource(pool));

		assertTrue(refused.getMessage().startsWith("DB_SOCKET_TIMEOUT_SECONDS"), refused.getMessage());
	}

	@ParameterizedTest
	@ValueSource(strings = { "postgresql://localhost:5432/not_shown", "jdbc:postgresql://localhost:5432?ApplicationName=not_shown" })
	void url_thatTheDriverCannotRead_stopsTheStartWithoutTheValue(String url) {
		HikariDataSource pool = pool(url);

		IllegalStateException refused = assertThrows(IllegalStateException.class, () -> flywaySource(pool));

		assertTrue(refused.getMessage().startsWith("DB_URL"), refused.getMessage());
		assertTrue(refused.getMessage().endsWith("jdbc:postgresql://host:port/database"), refused.getMessage());
		assertFalse(refused.getMessage().contains("not_shown"), "the message holds the URL");
	}

	/** Before the driver sees it: the driver writes such a URL, or its host with the password, into the log. */
	@ParameterizedTest
	@ValueSource(strings = { "postgresql://nobody:not_shown@localhost:5432/unused",
			"jdbc:postgresql://nobody:not_shown@localhost:5432/unused",
			"jdbc:postgresql://nobody:not_shown@localhost/unused",
			"jdbc:postgresql://localhost:5432?user=nobody&password=not_shown",
			"jdbc:postgresql://localhost:5432/unused?Password=not_shown",
			"jdbc:postgresql://localhost:5432/unused?user=not_shown" })
	void url_withAUserOrAPassword_stopsTheStartWithoutTheValue(String url) {
		HikariDataSource pool = pool(url);

		IllegalStateException refused = assertThrows(IllegalStateException.class, () -> flywaySource(pool));

		assertTrue(refused.getMessage().endsWith("DB_USERNAME and DB_PASSWORD."), refused.getMessage());
		assertFalse(refused.getMessage().contains("not_shown"), "the message holds the URL");
	}

	/**
	 * A server that takes the connection and never answers the sign-in: the start ends instead of waiting. Without TLS,
	 * because the driver waits 5 seconds at most for the answer to its question about that.
	 */
	@Test
	void connecting_toASilentServer_endsAtTheLoginLimitOfThePool() throws Exception {
		try (ServerSocket silent = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
			HikariDataSource pool = pool("jdbc:postgresql://127.0.0.1:" + silent.getLocalPort()
					+ "/unused?sslmode=disable");
			pool.addDataSourceProperty("loginTimeout", "1");
			DataSource own = flywaySource(pool);

			assertTimeoutPreemptively(Duration.ofSeconds(30), () -> assertThrows(SQLException.class, own::getConnection));
		}
	}

	@Test
	void source_thatIsNotThePool_stays() {
		DataSource other = new DriverManagerDataSource(URL);

		assertSame(other, flywaySource(other));
	}

	private static DataSource flywaySource(DataSource source) {
		FluentConfiguration configuration = new FluentConfiguration().dataSource(source);
		new FlywayConnectionConfig().flywayOutsideThePool(COMMAND_BOUND).customize(configuration);
		return configuration.getDataSource();
	}

	/** Not started: a pool made without arguments opens no connection before it is asked for one. */
	private static HikariDataSource pool(String url) {
		HikariDataSource pool = new HikariDataSource();
		pool.setDriverClassName("org.postgresql.Driver");
		pool.setJdbcUrl(url);
		pool.setUsername("nobody");
		pool.setPassword("unused");
		return pool;
	}
}
