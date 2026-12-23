package vn.sunvibe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.yaml.snakeyaml.Yaml;

/**
 * PostgreSQL logs errors without row values: started with the command of docker/test-env/compose.yaml, a refused write
 * leaves its message with the name of the constraint, and no value of the row or of the statement. Needs Docker.
 */
class PostgresLogTest {

	private static final Path COMPOSE = Path.of("..", "docker", "test-env", "compose.yaml");
	private static final String VALUE = "zqvalue";
	private static final String INSERT = "INSERT INTO people (phone, name, age) VALUES ";

	@Test
	void refusedWrite_leavesTheConstraintAndNoValue() throws Exception {
		try (PostgreSQLContainer postgres = new PostgreSQLContainer(PostgresContainerConfig.IMAGE)) {
			postgres.withCommand(composeCommand().toArray(String[]::new)).start();

			try (Connection connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(),
					postgres.getPassword()); Statement statement = connection.createStatement()) {
				statement.execute("CREATE TABLE people (phone text CONSTRAINT people_phone_once UNIQUE, "
						+ "name text NOT NULL, age int CONSTRAINT people_age_positive CHECK (age > 0))");
				insert(connection, VALUE + "-1", VALUE, 1);

				assertThrows(SQLException.class, () -> insert(connection, VALUE + "-1", VALUE, 1));
				assertThrows(SQLException.class, () -> insert(connection, VALUE + "-2", VALUE, -1));
				assertThrows(SQLException.class, () -> insert(connection, VALUE + "-3", null, 1));
				// As a script writes it: the values stand in the statement
				assertThrows(SQLException.class,
						() -> statement.execute(INSERT + "('" + VALUE + "-1', '" + VALUE + "', 1)"));
			}

			assertThat(postgres.getLogs()).contains("people_phone_once", "people_age_positive", "\"name\"")
					.doesNotContain(VALUE);
		}
	}

	private static void insert(Connection connection, String phone, String name, int age) throws SQLException {
		try (PreparedStatement insert = connection.prepareStatement(INSERT + "(?, ?, ?)")) {
			insert.setString(1, phone);
			insert.setString(2, name);
			insert.setInt(3, age);
			insert.executeUpdate();
		}
	}

	/** Empty when the file starts the image with its own command. */
	@SuppressWarnings("unchecked")
	private static List<String> composeCommand() throws IOException {
		Map<String, Object> compose = new Yaml().load(Files.readString(COMPOSE));
		return ((Map<String, Map<String, List<String>>>) compose.get("services")).get("postgres")
				.getOrDefault("command", List.of("postgres"));
	}
}
