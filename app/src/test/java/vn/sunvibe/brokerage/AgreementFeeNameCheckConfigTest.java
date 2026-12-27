package vn.sunvibe.brokerage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * The check that refuses an old English fee name (brokerage-agreement BR-8, E-16) has no switch in any shipped profile
 * (SV-522): the local API and the end-to-end runs refuse the names a deployed server refuses.
 */
class AgreementFeeNameCheckConfigTest {

	@Test
	void feeNameCheck_shippedProfiles_noSwitch() throws IOException {
		List<String> files = new ArrayList<>();
		List<String> switches = new ArrayList<>();
		for (Resource file : new PathMatchingResourcePatternResolver().getResources("classpath*:application*.yml")) {
			files.add(file.getFilename());
			for (PropertySource<?> source : new YamlPropertySourceLoader().load(file.getFilename(), file)) {
				Arrays.stream(((EnumerablePropertySource<?>) source).getPropertyNames())
						.filter(name -> name.startsWith("app.brokerage.fee-name-check"))
						.forEach(name -> switches.add(file.getFilename() + " " + name + "=" + source.getProperty(name)));
			}
		}

		assertTrue(files.containsAll(List.of("application.yml", "application-dev.yml", "application-lan.yml",
				"application-prod.yml")), files.toString());
		assertEquals(List.of(), switches);
	}
}
