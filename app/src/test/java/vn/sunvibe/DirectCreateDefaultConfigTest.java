package vn.sunvibe;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The legacy POST /api/v1/properties is closed in every environment that does not open it itself (SV-217): the shipped
 * default is off and no profile file turns it on. Reads the files, so it does not depend on the environment variables of
 * the machine it runs on.
 */
class DirectCreateDefaultConfigTest {

	private static final String KEY = "app.property.direct-create.enabled";

	@Test
	void baseConfig_directCreate_isOffByDefault() throws IOException {
		assertEquals("${PROPERTY_DIRECT_CREATE_ENABLED:false}", value("application.yml"));
	}

	@ParameterizedTest
	@ValueSource(strings = { "application-dev.yml", "application-lan.yml", "application-prod.yml", "application-test.yml" })
	void profileFile_doesNotSetDirectCreate(String file) throws IOException {
		assertNull(value(file));
	}

	private static String value(String name) throws IOException {
		List<PropertySource<?>> sources = new YamlPropertySourceLoader().load(name, new ClassPathResource(name));
		return sources.stream()
				.map(source -> source.getProperty(KEY))
				.filter(Objects::nonNull)
				.map(String::valueOf)
				.findFirst()
				.orElse(null);
	}
}
