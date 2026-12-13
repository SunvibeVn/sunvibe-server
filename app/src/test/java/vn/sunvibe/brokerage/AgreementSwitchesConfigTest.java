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
 * The switch on sending agreements to owners as shipped (brokerage-agreement BR-19, evidence gap Q-1 / SV-180; E05-S4
 * spec S4-D8, SD-7): off in the base profile, which the prod profile does not override, and on in the dev and test
 * profiles. The raw values are compared, as OwnerIntakeEnabledConfigTest does, so an env var set on the machine running
 * the tests does not change the result.
 */
class AgreementSwitchesConfigTest {

	private static final String KEY = "app.brokerage.owner-sending.enabled";
	private static final String FEE_NAME_CHECK_KEY = "app.brokerage.fee-name-check.enabled";

	@Test
	void ownerSending_profiles_offInBaseAndProdOnInDevAndTest() throws IOException {
		assertEquals("${BROKERAGE_OWNER_SENDING_ENABLED:false}", value("application.yml"));
		assertNull(value("application-prod.yml"), "prod keeps the base profile's value");
		assertEquals("${BROKERAGE_OWNER_SENDING_ENABLED:true}", value("application-dev.yml"));
		assertEquals("${BROKERAGE_OWNER_SENDING_ENABLED:true}", value("application-test.yml"));
	}

	/**
	 * E05-S9a spec S9a-D12, SW-1 (brokerage-agreement E-16, D9-20): the fee-name check is on in the base profile, which
	 * the test profile keeps, so the API tests run with it; the dev profile alone turns it off until the UI's end-to-end
	 * run writes Vietnamese fee names (spec section 10). The guard of RuntimeAgreementSwitches keeps it on outside dev,
	 * test and lan.
	 */
	@Test
	void feeNameCheck_profiles_offInDevOnInTest() throws IOException {
		assertEquals("true", value("application.yml", FEE_NAME_CHECK_KEY));
		assertNull(value("application-test.yml", FEE_NAME_CHECK_KEY), "test keeps the base profile's value");
		assertNull(value("application-prod.yml", FEE_NAME_CHECK_KEY), "prod keeps the base profile's value");
		assertEquals("false", value("application-dev.yml", FEE_NAME_CHECK_KEY));
	}

	private static String value(String name, String key) throws IOException {
		List<PropertySource<?>> sources = new YamlPropertySourceLoader().load(name, new ClassPathResource(name));
		return sources.stream()
				.map(source -> source.getProperty(key))
				.filter(Objects::nonNull)
				.map(String::valueOf)
				.findFirst()
				.orElse(null);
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
