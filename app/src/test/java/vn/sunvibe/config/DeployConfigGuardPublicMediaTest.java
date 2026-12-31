package vn.sunvibe.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/**
 * The two secrets of the public photo store among those a deployed instance compares (listing-publish E06-S14 spec 5.10):
 * neither may hold the value of another secret, nor of each other. Beside {@link DeployConfigGuardTest}, whose cases stay.
 */
class DeployConfigGuardPublicMediaTest {

	private static final String SHARED = "shared-value-0000-0000-0000";

	@ParameterizedTest
	@CsvSource({
			"LISTING_PUBLIC_MEDIA_S3_SECRET_ACCESS_KEY, app.listing.public-media.s3.secret-access-key, MAIL_PASSWORD",
			"LISTING_PUBLIC_MEDIA_PURGE_TOKEN, app.listing.public-media.cloudflare.purge-token, MAIL_PASSWORD",
			"LISTING_PUBLIC_MEDIA_PURGE_TOKEN, app.listing.public-media.cloudflare.purge-token,"
					+ " LISTING_PUBLIC_MEDIA_S3_SECRET_ACCESS_KEY" })
	void publicMediaSecrets_equalAnotherText_refused(String variable, String property, String other) throws IOException {
		Map<String, Object> variables = ownKeys();
		variables.put(variable, SHARED);
		DeployConfigGuard.check(prod(variables));

		variables.put(other, SHARED);

		assertThatThrownBy(() -> DeployConfigGuard.check(prod(variables))).isInstanceOf(IllegalStateException.class)
				.hasMessageContaining(variable + " (" + property + ")").hasMessageContaining(other + " (")
				.hasMessageContaining("the same value")
				.satisfies(refusal -> assertThat(refusal.getMessage()).doesNotContain(SHARED));
	}

	/** The required keys, each its own; plainly made up. */
	private static Map<String, Object> ownKeys() {
		Map<String, Object> variables = new HashMap<>();
		for (String name : List.of("JWT_SECRET", "AUTH_OTP_HASH_KEY", "ACQUISITION_HASH_KEY", "ID_CARD_CRYPTO_KEY",
				"ID_CARD_CRYPTO_INDEX_KEY")) {
			byte[] key = new byte[32];
			key[0] = (byte) (variables.size() + 1);
			variables.put(name, Base64.getEncoder().encodeToString(key));
		}
		variables.put("DB_PASSWORD", "database-password-0000");
		return variables;
	}

	/** The production files over the given variables only, without those of this machine. */
	private static StandardEnvironment prod(Map<String, Object> variables) throws IOException {
		StandardEnvironment environment = new StandardEnvironment() {
			@Override
			protected void customizePropertySources(MutablePropertySources sources) {
				// Nothing of the machine
			}
		};
		environment.setActiveProfiles("prod");
		environment.getPropertySources().addLast(new MapPropertySource("variables", variables));
		for (String file : List.of("application-prod.yml", "application.yml")) {
			new YamlPropertySourceLoader().load(file, new ClassPathResource(file))
					.forEach(environment.getPropertySources()::addLast);
		}
		return environment;
	}
}
