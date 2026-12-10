package vn.sunvibe.brokerage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * The switch of the landlord's online answers as shipped (brokerage-agreement BR-10, US-2 AC-2, E-19; E05-S11 spec
 * S11-D16 item 3, OP-5): false in the base profile, absent from the prod and lan profiles, true in the dev and test
 * profiles, each a literal without an environment placeholder. The raw values are compared, as
 * {@link AgreementSwitchesConfigTest} does, so an env var set on the machine running the tests does not change the
 * result; the profile guard of RuntimeAgreementSwitches closes it outside dev, test and lan whatever the value.
 */
class AgreementOnlineAnswersConfigTest {

	private static final String KEY = "app.brokerage.owner-online-answers.enabled";

	@Test
	void ownerOnlineAnswers_profiles_offInBaseAndProdOnInDevAndTest() throws IOException {
		assertEquals("false", value("application.yml"));
		assertNull(value("application-prod.yml"), "prod keeps the base profile's value");
		assertNull(value("application-lan.yml"), "lan runs with dev and keeps its value");
		assertEquals("true", value("application-dev.yml"));
		assertEquals("true", value("application-test.yml"));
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
