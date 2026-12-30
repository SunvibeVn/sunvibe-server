package vn.sunvibe.config;

import java.sql.SQLException;
import java.time.Duration;
import java.util.Locale;
import java.util.Properties;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

import com.zaxxer.hikari.HikariDataSource;

/**
 * Flyway migrates on connections of its own, with the URL, the user and the driver settings of the pool except its read
 * limit: a migration may run for longer than any statement of the application (SV-462). {@code spring.flyway.url} would
 * do the first half only; it leaves out {@code data-source-properties}, so also keep-alive and the setting that keeps row
 * values out of errors. Hikari's own settings, such as {@code connection-init-sql}, do not reach Flyway.
 *
 * <p>Flyway is the first to use the database, so a read limit or a URL that cannot work stops the start here, before a
 * migration has run.
 */
@Configuration(proxyBeanMethods = false)
public class FlywayConnectionConfig {

	private static final String READ_LIMIT = "socketTimeout";

	/**
	 * Unwraps a wrapped pool, and leaves a data source alone that is not the pool, such as one of
	 * {@code spring.flyway.url}.
	 */
	@Bean
	FlywayConfigurationCustomizer flywayOutsideThePool(@Value("${app.command.bound:10s}") Duration commandBound) {
		return configuration -> {
			DataSource source = configuration.getDataSource();
			try {
				if (source.isWrapperFor(HikariDataSource.class)) {
					configuration.dataSource(ownConnections(source.unwrap(HikariDataSource.class), commandBound));
				}
			} catch (SQLException e) {
				throw new IllegalStateException("could not read the settings of the connection pool", e);
			}
		};
	}

	private static DataSource ownConnections(HikariDataSource pool, Duration commandBound) throws SQLException {
		Properties settings = new Properties();
		settings.putAll(pool.getDataSourceProperties());
		requireUsable((String) settings.remove(READ_LIMIT), commandBound);
		requireNoCredentials(pool.getJdbcUrl());
		SimpleDriverDataSource own = DataSourceBuilder.create().type(SimpleDriverDataSource.class)
				.url(pool.getJdbcUrl()).username(pool.getUsername()).password(pool.getPassword())
				.driverClassName(pool.getDriverClassName()).build();
		if (!own.getDriver().acceptsURL(pool.getJdbcUrl())) {
			throw new IllegalStateException("DB_URL (spring.datasource.url) is no URL the database driver can read;"
					+ " the form is jdbc:postgresql://host:port/database");
		}
		own.setConnectionProperties(settings);
		return own;
	}

	/** Before the driver sees the URL: its log lines and errors can hold the URL, or the host with what stands before it. */
	private static void requireNoCredentials(String url) {
		String lower = url.toLowerCase(Locale.ROOT);
		if (lower.contains("@") || lower.contains("user=") || lower.contains("password=")) {
			throw new IllegalStateException("DB_URL (spring.datasource.url) holds a user or a password:"
					+ " they belong in DB_USERNAME and DB_PASSWORD.");
		}
	}

	/** A limit within the bound of a command would end a command before its own limit can answer 503. */
	private static void requireUsable(String readLimit, Duration commandBound) {
		boolean usable = readLimit == null || readLimit.matches("\\d{1,6}")
				&& (Integer.parseInt(readLimit) == 0 || Integer.parseInt(readLimit) > commandBound.toSeconds());
		if (!usable) {
			throw new IllegalStateException("DB_SOCKET_TIMEOUT_SECONDS is 0 (no limit) or a whole number of seconds above"
					+ " app.command.bound (" + commandBound.toSeconds() + "), with 6 digits at most.");
		}
	}
}
