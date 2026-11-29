package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import vn.sunvibe.auth.core.application.usecase.staff.LeadAssigneeAccount;
import vn.sunvibe.auth.core.application.usecase.staff.LeadAssigneeAccountUseCase;

/**
 * The adapter answers listing's staff names of its takedown and archive records (listing-publish E06-S9 spec E06S9-D13,
 * ST-16; ADR-009) with auth's published directory, and only forwards; an empty question costs no lookup.
 */
class AuthListingStaffDirectoryAdapterTest {

	private static final String STAFF = "01JLSTAFF00000000000000000";
	private static final String UNKNOWN = "01JLUNKNOWN000000000000000";

	private final List<Set<String>> calls = new ArrayList<>();

	private final AuthListingStaffDirectoryAdapter adapter = new AuthListingStaffDirectoryAdapter(
			new LeadAssigneeAccountUseCase() {
				@Override
				public boolean isEligibleOwnerLeadAssignee(String userId) {
					throw new UnsupportedOperationException("listing asks names only");
				}

				@Override
				public boolean canSignIn(String userId) {
					throw new UnsupportedOperationException("listing asks names only");
				}

				@Override
				public List<LeadAssigneeAccount> listEligibleOwnerLeadAssignees() {
					throw new UnsupportedOperationException("listing asks names only");
				}

				@Override
				public Map<String, String> findStaffDisplayNames(Collection<String> userIds) {
					calls.add(Set.copyOf(userIds));
					return Map.of(STAFF, "Nguyen Van A");
				}
			});

	@Test
	void displayNames_ids_forwardedAnswered() {
		assertEquals(Map.of(STAFF, "Nguyen Van A"), adapter.displayNames(List.of(STAFF, UNKNOWN)));
		assertEquals(List.of(Set.of(STAFF, UNKNOWN)), calls);
	}

	@Test
	void displayNames_empty_noLookup() {
		assertEquals(Map.of(), adapter.displayNames(List.of()));
		assertEquals(List.of(), calls);
	}
}
