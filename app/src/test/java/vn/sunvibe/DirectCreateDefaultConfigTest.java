package vn.sunvibe;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.PropertiesPropertySourceLoader;
import org.springframework.boot.env.PropertySourceLoader;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The legacy POST /api/v1/properties is closed in every environment that does not open it itself (SV-217): the shipped
 * default is off and no profile file sets it, in any of its documents or spellings. The profile files are found, not
 * listed, so one added later is covered, also under config/, which Spring Boot reads after the root. Reads the files,
 * so it does not depend on the environment variables of the machine it runs on.
 */
class DirectCreateDefaultConfigTest {

	private static final ConfigurationPropertyName KEY = ConfigurationPropertyName.of("app.property.direct-create.enabled");

	@Test
	void baseConfig_directCreate_isOffByDefault() throws IOException {
		assertEquals(List.of("${PROPERTY_DIRECT_CREATE_ENABLED:false}"), values(new ClassPathResource("application.yml")));
	}

	/** Spring Boot prefers an application.properties beside the file above, so there is none. */
	@Test
	void baseConfig_isTheOnlyOneInTheRoot() throws IOException {
		assertEquals(List.of("application.yml"), find("application.*").stream().map(Resource::getFilename).toList());
	}

	@ParameterizedTest
	@MethodSource("profileFiles")
	void profileFile_doesNotSetDirectCreate(Resource file) throws IOException {
		assertEquals(List.of(), values(file), file.getFilename());
	}

	/** A search that misses the shipped files would leave them unchecked. */
	@Test
	void profileFiles_areFound() throws IOException {
		List<String> names = profileFiles().stream().map(Resource::getFilename).toList();

		assertTrue(names.containsAll(List.of("application-dev.yml", "application-lan.yml", "application-prod.yml",
				"application-test.yml", "application.yml")), names.toString());
	}

	/** Spring Boot reads a camel-case key and a second document too, so the search has to see them. */
	@Test
	void values_seeEveryDocumentAndSpelling() throws IOException {
		String yaml = """
				app.property.directCreate.enabled: true
				---
				app:
				  property:
				    direct-create:
				      enabled: false
				""";

		assertEquals(List.of("true", "false"), values(new ByteArrayResource(yaml.getBytes(StandardCharsets.UTF_8)) {
			@Override
			public String getFilename() {
				return "application-sample.yml";
			}
		}));
	}

	/** The files that override the base file: the profile files, and the base and profile files under config/. */
	static List<Resource> profileFiles() throws IOException {
		List<Resource> files = new ArrayList<>();
		for (String pattern : List.of("application-*.*", "config/application.*", "config/application-*.*")) {
			files.addAll(find(pattern));
		}
		return files;
	}

	private static List<Resource> find(String pattern) throws IOException {
		return List.of(new PathMatchingResourcePatternResolver().getResources("classpath*:" + pattern));
	}

	private static List<String> values(Resource file) throws IOException {
		PropertySourceLoader loader = file.getFilename().endsWith(".properties") ? new PropertiesPropertySourceLoader()
				: new YamlPropertySourceLoader();
		List<String> values = new ArrayList<>();
		for (PropertySource<?> document : loader.load(file.getFilename(), file)) {
			var property = ConfigurationPropertySources.from(document).iterator().next().getConfigurationProperty(KEY);
			if (property != null) {
				values.add(String.valueOf(property.getValue()));
			}
		}
		return values;
	}
}
