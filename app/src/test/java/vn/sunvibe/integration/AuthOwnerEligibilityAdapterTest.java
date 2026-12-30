package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import vn.sunvibe.auth.core.application.usecase.role.OwnerStanding;

/**
 * The adapter answers which landlords of a set hold no staff role with auth-service's published owner standings, and only
 * translates (E05-S12 spec S12-D2; brokerage-agreement BR-4; ADR-009): O2 cannot sign in and is no staff account.
 */
class AuthOwnerEligibilityAdapterTest {

	private final List<String> calls = new ArrayList<>();

	private final AuthOwnerEligibilityAdapter adapter = new AuthOwnerEligibilityAdapter(userIds -> {
		calls.add("ownerStandings " + userIds);
		return Map.of("O1", new OwnerStanding(true, true, 0), "O2", new OwnerStanding(false, true, 3),
				"O3", new OwnerStanding(false, false, -1));
	});

	@Test
	void nonStaffAccounts_keepsThoseWithTheFact() {
		assertEquals(Set.of("O1", "O2"), adapter.nonStaffAccounts(List.of("O1", "O2", "O3")));
		assertEquals(List.of("ownerStandings [O1, O2, O3]"), calls);
	}
}
