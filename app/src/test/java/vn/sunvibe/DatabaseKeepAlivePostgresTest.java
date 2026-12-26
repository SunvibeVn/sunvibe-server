package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.Map;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.yaml.snakeyaml.Yaml;

import com.zaxxer.hikari.HikariDataSource;

/**
 * SV-462: a connection of the pool asks the system to look for a database that went away without a word, and the API
 * container of the test environment does so after a minute, not after the two hours Linux waits by itself. Needs Docker. No other class uses this context, so it
 * leaves Spring's cache when done.
 */
@SpringBootTest(classes = DatabaseKeepAlivePostgresTest.PoolOnly.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
		properties = "spring.flyway.enabled=false")
@ActiveProfiles("test")
@DirtiesContext
class DatabaseKeepAlivePostgresTest {

	private static final Path COMPOSE = Path.of("..", "docker", "test-env", "compose.yaml");

	@Autowired
	private DataSource dataSource;

	@Test
	void pooledConnection_asksForKeepAlive() throws Exception {
		try (Connection connection = dataSource.getConnection()) {
			assertTrue(DriverSocket.of(connection).getKeepAlive(), "the socket to the database has no keep-alive");
		}
	}

	/** The driver's warnings of a URL it cannot read hold the URL or its host. */
	@Test
	void driver_doesNotLogTheUrl() {
		assertFalse(LoggerFactory.getLogger("org.postgresql.Driver").isWarnEnabled());
		assertFalse(LoggerFactory.getLogger("org.postgresql.util.PGPropertyUtil").isWarnEnabled());
	}

	/** What it does: FlywayConnectionConfigTest. */
	@Test
	void pool_hasALimitToOpenAConnection() throws Exception {
		assertEquals("30", dataSource.unwrap(HikariDataSource.class).getDataSourceProperties().getProperty("loginTimeout"));
	}

	/** No read limit unless DB_SOCKET_TIMEOUT_SECONDS is set: the longest statement of the application is not known yet. */
	@Test
	void pooledConnection_withoutTheSetting_hasNoReadLimit() throws Exception {
		try (Connection connection = dataSource.getConnection()) {
			assertEquals(0, DriverSocket.of(connection).getSoTimeout());
		}
	}

	@Test
	@SuppressWarnings("unchecked")
	void apiContainer_looksForALostConnectionAfterAMinute() throws IOException {
		Map<String, Object> compose = new Yaml().load(Files.readString(COMPOSE));
		Map<String, Object> api = ((Map<String, Map<String, Object>>) compose.get("services")).get("api");

		assertEquals(Map.of("net.ipv4.tcp_keepalive_time", 60, "net.ipv4.tcp_keepalive_intvl", 10,
				"net.ipv4.tcp_keepalive_probes", 6), api.get("sysctls"));
	}

	@Configuration(proxyBeanMethods = false)
	@ImportAutoConfiguration(DataSourceAutoConfiguration.class)
	@Import(PostgresContainerConfig.class)
	static class PoolOnly {
	}
}
