package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.cache.ContextCacheUtils;

/**
 * SV-322: the app test run keeps at most 16 Spring contexts in the test framework's cache, so the contexts it loads
 * fit the test heap of 2 GB. The cap comes from spring.properties at the root of the test classpath, which Spring's
 * SpringProperties reads; this test reads it the way the test framework does.
 */
class TestContextCacheConfigTest {

	@Test
	void maxCacheSize_appTestClasspath_isSixteen() {
		assertEquals(16, ContextCacheUtils.retrieveMaxCacheSize());
	}
}
