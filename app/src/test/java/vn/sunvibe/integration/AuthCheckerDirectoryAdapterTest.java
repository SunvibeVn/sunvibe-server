package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * The adapter only passes on who may check a landlord now (property-create paper-owner spec 4.6, 7.5, ADR-009): an empty
 * answer reads as nobody, a failure passes through.
 */
class AuthCheckerDirectoryAdapterTest {

	@Test
	void activeCheckers_forwardsTheIds() {
		Set<String> answer = new HashSet<>(Set.of("01MANAGER", "01ADMIN"));

		Set<String> checkers = new AuthCheckerDirectoryAdapter(() -> answer).activeCheckers();
		answer.add("01LATER");

		assertEquals(Set.of("01MANAGER", "01ADMIN"), checkers);
		assertThrows(UnsupportedOperationException.class, () -> checkers.add("01OTHER"));
	}

	@Test
	void activeCheckers_noAnswer_isNobody() {
		assertEquals(Set.of(), new AuthCheckerDirectoryAdapter(Set::of).activeCheckers());
	}

	@Test
	void activeCheckers_providerFails_failurePasses() {
		IllegalStateException failure = new IllegalStateException("no answer");
		AuthCheckerDirectoryAdapter adapter = new AuthCheckerDirectoryAdapter(() -> {
			throw failure;
		});

		assertSame(failure, assertThrows(IllegalStateException.class, adapter::activeCheckers));
	}
}
