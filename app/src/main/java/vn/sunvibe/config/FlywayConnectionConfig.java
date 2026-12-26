package vn.sunvibe.config;

import java.sql.SQLException;
import java.util.Properties;

import javax.sql.DataSource;

import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

import com.zaxxer.hikari.HikariDataSource;

/**
 * Flyway migrates on connections of its own, with the settings of the pool except its read limit: a migration may run for
 * longer than any statement of the application (SV-462). {@code spring.flyway.url} would do the first half only; it
 * leaves out {@code data-source-properties}, so also keep-alive and the setting that keeps row values out of errors.
 */
@Configuration(proxyBeanMethods = false)
public class FlywayConnectionConfig {

	private static final String READ_LIMIT = "socketTimeout";

	/** Leaves a data source alone that is not the pool, such as one of {@code spring.flyway.url}. */
	@Bean
	FlywayConfigurationCustomizer flywayOutsideThePool() {
		return configuration -> {
			DataSource source = configuration.getDataSource();
			try {
				if (source.isWrapperFor(HikariDataSource.class)) {
					configuration.dataSource(withoutReadLimit(source.unwrap(HikariDataSource.class)));
				}
			} catch (SQLException e) {
				throw new IllegalStateException("could not read the settings of the connection pool", e);
			}
		};
	}

	private static DataSource withoutReadLimit(HikariDataSource pool) {
		Properties settings = new Properties();
		settings.putAll(pool.getDataSourceProperties());
		settings.remove(READ_LIMIT);
		SimpleDriverDataSource own = DataSourceBuilder.create().type(SimpleDriverDataSource.class)
				.url(pool.getJdbcUrl()).username(pool.getUsername()).password(pool.getPassword())
				.driverClassName(pool.getDriverClassName()).build();
		own.setConnectionProperties(settings);
		return own;
	}
}
