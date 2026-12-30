package vn.sunvibe;

import java.net.Socket;
import java.sql.Connection;

import org.springframework.test.util.ReflectionTestUtils;

/**
 * The socket the PostgreSQL driver opened for a connection: a misspelt name of a driver setting is no error for the
 * driver, the socket shows it. By reflection, because the driver is no dependency of the compile class path.
 */
final class DriverSocket {

	private DriverSocket() {
	}

	static Socket of(Connection connection) throws Exception {
		Object driver = connection.unwrap(Class.forName("org.postgresql.jdbc.PgConnection"));
		Object executor = ReflectionTestUtils.invokeMethod(driver, "getQueryExecutor");
		Object stream = ReflectionTestUtils.getField(executor, "pgStream");
		return ReflectionTestUtils.invokeMethod(stream, "getSocket");
	}
}
