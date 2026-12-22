package vn.sunvibe.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

/**
 * The phone channel a deployment gets when nobody sets it (auth-email-access spec 4.5). The {@code test} profile
 * switches it on, so most API tests do not run the shipped default; {@code PhoneChannelOffApiPostgresTest},
 * {@code AuthV1EmailLoginApiPostgresTest} and {@code AuthV1EmailRegistrationApiPostgresTest} set {@code off} themselves,
 * because {@code off} is that default (SV-254). Another default needs tests of its own.
 */
class PhoneChannelDefaultConfigTest {

	private static final String MODE = "app.auth.phone.mode";

	@Test
	void baseProfile_phoneMode_isOffUnlessTheEnvironmentSetsIt() throws IOException {
		assertEquals(List.of("${AUTH_PHONE_MODE:off}"), values("application.yml"));
	}

	@Test
	void prodProfile_doesNotSetThePhoneMode() throws IOException {
		assertTrue(values("application-prod.yml").isEmpty());
	}

	private static List<String> values(String file) throws IOException {
		return new YamlPropertySourceLoader().load(file, new ClassPathResource(file)).stream()
				.map(source -> source.getProperty(MODE)).filter(Objects::nonNull).map(String::valueOf).toList();
	}
}
