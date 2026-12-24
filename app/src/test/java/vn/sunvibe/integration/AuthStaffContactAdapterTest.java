package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import vn.sunvibe.auth.core.application.usecase.staff.StaffPhoneUseCase;
import vn.sunvibe.property.core.application.shared.external.user.StaffContactPort;

/**
 * The adapter passes auth's answer about staff phones on and closes the gap of a missing one (property-create paper-owner
 * spec 7.5, PL-23, PS-12, ADR-009): a phone without an answer is a staff phone, a failure passes through.
 */
class AuthStaffContactAdapterTest {

	private static final String STAFF = "+84900000001";
	private static final String FREE = "+84900000002";

	@Test
	void standings_forwardsThePhonesAndTheAnswer() {
		List<Set<String>> calls = new ArrayList<>();
		StaffContactPort adapter = new AuthStaffContactAdapter(phones -> {
			calls.add(Set.copyOf(phones));
			return Map.of(STAFF, true, FREE, false);
		});

		assertEquals(Map.of(STAFF, true, FREE, false), adapter.standings(Set.of(STAFF, FREE)));
		assertEquals(List.of(Set.of(STAFF, FREE)), calls);
	}

	@Test
	void standings_missingAnswerIsStaff() {
		StaffContactPort adapter = new AuthStaffContactAdapter(phones -> Map.of(FREE, false));

		assertEquals(Map.of(STAFF, true, FREE, false), adapter.standings(Set.of(STAFF, FREE)));
	}

	@Test
	void standings_providerFails_failurePasses() {
		IllegalStateException failure = new IllegalStateException("no answer");
		StaffContactPort adapter = new AuthStaffContactAdapter(phones -> {
			throw failure;
		});

		assertSame(failure, assertThrows(IllegalStateException.class, () -> adapter.standings(Set.of(STAFF))));
	}

	@Test
	void standings_maxPhones_sameAsUseCase() {
		assertEquals(StaffPhoneUseCase.MAX_PHONES, StaffContactPort.MAX_PHONES);
	}
}
