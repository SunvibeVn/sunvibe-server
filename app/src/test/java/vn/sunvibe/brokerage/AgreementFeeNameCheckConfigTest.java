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
 * The switch of the fee-name check as shipped (brokerage-agreement BR-8, E-16; E05-S9b spec S9b-D12, SW-1): on in the
 * base profile, off in the dev profile alone, absent from the prod, lan and test profiles, so the API tests run with the
 * check on; each a literal without an environment placeholder. The raw values are compared, as
 * {@link AgreementOnlineAnswersConfigTest} does; the profile guard of RuntimeAgreementSwitches keeps the check on outside
 * dev, test and lan whatever the value.
 */
class AgreementFeeNameCheckConfigTest {

	private static final String KEY = "app.brokerage.fee-name-check.enabled";

	@Test
	void feeNameCheck_profiles_onInBaseOffInDev() throws IOException {
		assertEquals("true", value("application.yml"));
		assertEquals("false", value("application-dev.yml"));
		assertNull(value("application-prod.yml"), "prod keeps the base profile's value");
		assertNull(value("application-lan.yml"), "lan runs with dev and keeps its value");
		assertNull(value("application-test.yml"), "the tests run with the check on");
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
