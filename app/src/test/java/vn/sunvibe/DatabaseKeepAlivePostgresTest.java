package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.Map;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.yaml.snakeyaml.Yaml;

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

	/**
	 * Read from the socket the driver opened: a misspelt name in application.yml is no error for the driver. By reflection,
	 * because the driver is no dependency of the compile class path.
	 */
	@Test
	void pooledConnection_asksForKeepAlive() throws Exception {
		try (Connection connection = dataSource.getConnection()) {
			Object driver = connection.unwrap(Class.forName("org.postgresql.jdbc.PgConnection"));
			Object executor = ReflectionTestUtils.invokeMethod(driver, "getQueryExecutor");
			Object stream = ReflectionTestUtils.getField(executor, "pgStream");
			Socket socket = ReflectionTestUtils.invokeMethod(stream, "getSocket");

			assertTrue(socket.getKeepAlive(), "the socket to the database has no keep-alive");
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
